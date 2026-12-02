package com.aiops.assistant.integration;

import com.aiops.assistant.entity.Alert;
import com.aiops.assistant.repository.AlertRepository;
import com.aiops.assistant.repository.DiagnosisResultRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Diagnosis 可靠性 —— 真实 MySQL 8 集成测试。
 *
 * <p>不使用任何 Mockito 模拟 Repository；不调用真实 DashScope / AI。
 *
 * <p>运行方式（显式执行，不进入默认 mvn test）：
 * <pre>
 *   -Dit.mysql.url=jdbc:mysql://127.0.0.1:33306/aiops_it?useSSL=false&amp;allowPublicKeyRetrieval=true&amp;serverTimezone=Asia/Shanghai
 *   -Dit.mysql.username=it_user
 *   -Dit.mysql.password=it_pass
 * </pre>
 * 数据库由外部一次性容器提供（独立库，测后销毁），不接触开发库。
 */
@DataJpaTest(properties = {
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.MySQL8Dialect"
})
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class DiagnosisReliabilityMySqlIT {

    private static final String IT_URL = resolve("it.mysql.url", "IT_MYSQL_URL", null);
    private static final String IT_USERNAME = resolve("it.mysql.username", "IT_MYSQL_USERNAME", "it_user");
    private static final String IT_PASSWORD = resolve("it.mysql.password", "IT_MYSQL_PASSWORD", "it_pass");

    private static String resolve(String systemProperty, String env, String defaultValue) {
        String value = System.getProperty(systemProperty);
        if (value == null || value.trim().isEmpty()) {
            value = System.getenv(env);
        }
        if (value == null || value.trim().isEmpty()) {
            return defaultValue;
        }
        return value;
    }

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        if (IT_URL == null || IT_URL.trim().isEmpty()) {
            throw new IllegalStateException(
                    "缺少 -Dit.mysql.url：本集成测试要求独立 MySQL 实例，禁止使用开发数据库");
        }
        registry.add("spring.datasource.url", () -> IT_URL);
        registry.add("spring.datasource.username", () -> IT_USERNAME);
        registry.add("spring.datasource.password", () -> IT_PASSWORD);
    }

    @Autowired
    private DiagnosisResultRepository diagnosisRepository;
    @Autowired
    private AlertRepository alertRepository;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PlatformTransactionManager transactionManager;

    private long alertIdSeed = 9000L;

    @BeforeEach
    void setUp() {
        ensureUniqueActiveConstraint();
        // 生产库 rag_hit 为 NOT NULL DEFAULT 0；Hibernate 建表不带默认值，这里补齐以保持行为一致
        jdbc.execute("ALTER TABLE diagnosis_results ALTER COLUMN rag_hit SET DEFAULT 0");
        jdbc.update("DELETE FROM diagnosis_results");
        jdbc.update("DELETE FROM alerts");
    }

    // =================================================================
    // 测试 1：并发领取
    // =================================================================
    @Test
    void concurrentClaim_onlyOneWorkerWins() throws Exception {
        long alertId = nextAlertId();
        long id = insertTask(alertId, "PENDING", 0, 3, null);

        String tokenA = "token-A";
        String tokenB = "token-B";
        List<Integer> results = runConcurrently(
                () -> txTemplate().execute(s -> diagnosisRepository.claimPending(id, tokenA, LocalDateTime.now())),
                () -> txTemplate().execute(s -> diagnosisRepository.claimPending(id, tokenB, LocalDateTime.now())));

        assertEquals(1, results.stream().filter(r -> r != null && r == 1).count(), "只能有一个线程领取成功");
        assertEquals(1, results.stream().filter(r -> r != null && r == 0).count(), "另一个线程必须返回 0");

        assertEquals("RUNNING", jdbc.queryForObject(
                "SELECT status FROM diagnosis_results WHERE id=?", String.class, id));
        assertEquals(1, jdbc.queryForObject(
                "SELECT attempts FROM diagnosis_results WHERE id=?", Integer.class, id));
        String winner = jdbc.queryForObject(
                "SELECT claim_token FROM diagnosis_results WHERE id=?", String.class, id);
        assertNotNull(winner);
        int indexA = results.get(0);
        int indexB = results.get(1);
        if (indexA == 1) {
            assertEquals(tokenA, winner);
            assertEquals(0, indexB);
        } else {
            assertEquals(tokenB, winner);
            assertEquals(1, indexB);
        }
    }

    // =================================================================
    // 测试 2：并发创建活跃任务（唯一约束）
    // =================================================================
    @Test
    void concurrentInsert_onlyOneActiveTaskCreated() throws Exception {
        long alertId = nextAlertId();

        List<Integer> results = runConcurrently(
                () -> txTemplate().execute(s -> diagnosisRepository.insertPendingIfAbsent(alertId, null, "AUTO", 3)),
                () -> txTemplate().execute(s -> diagnosisRepository.insertPendingIfAbsent(alertId, null, "AUTO", 3)));

        // 注意：MySQL Connector/J 默认 useAffectedRows=false（CLIENT_FOUND_ROWS），
        // ON DUPLICATE KEY UPDATE 的“重复无变更”也会返回 1，因此无法用返回值区分新建/复用。
        // 此处验证真正的核心约束：并发调用不抛异常，且最终只有一条活跃记录。
        assertEquals(2, results.size());
        results.forEach(r -> assertNotNull(r));
        results.forEach(r -> assertTrue(r == 1 || r == 0 || r == 2, "返回值只能是 MySQL 约定的 0/1/2"));
        assertTrue(results.stream().anyMatch(r -> r != null && r == 1), "至少有一次调用报告了插入/命中");

        Integer rows = jdbc.queryForObject(
                "SELECT COUNT(*) FROM diagnosis_results WHERE alert_id=?", Integer.class, alertId);
        assertEquals(1, rows, "同一 alert 只能存在一条活跃任务");
        assertEquals("PENDING", jdbc.queryForObject(
                "SELECT status FROM diagnosis_results WHERE alert_id=?", String.class, alertId));
    }

    // =================================================================
    // 测试 3：Alert + DiagnosisResult 事务回滚 / 提交
    // =================================================================
    @Test
    void alertAndDiagnosis_rollbackTogether() {
        assertThrows(IllegalStateException.class, () -> new TransactionTemplate(transactionManager)
                .executeWithoutResult(status -> {
                    Alert alert = createAlert("it-rollback");
                    diagnosisRepository.insertPendingIfAbsent(alert.getId(), null, "AUTO", 3);
                    throw new IllegalStateException("simulated business failure");
                }));

        assertEquals(0, count("SELECT COUNT(*) FROM alerts"));
        assertEquals(0, count("SELECT COUNT(*) FROM diagnosis_results"));
    }

    @Test
    void alertAndDiagnosis_commitTogether() {
        new TransactionTemplate(transactionManager).executeWithoutResult(status -> {
            Alert alert = createAlert("it-commit");
            diagnosisRepository.insertPendingIfAbsent(alert.getId(), null, "AUTO", 3);
        });

        assertEquals(1, count("SELECT COUNT(*) FROM alerts"));
        assertEquals(1, count("SELECT COUNT(*) FROM diagnosis_results"));
    }

    // =================================================================
    // 测试 4：旧 Worker fencing
    // =================================================================
    @Test
    void staleWorker_cannotOverwriteNewWorkerSuccess() {
        long alertId = nextAlertId();
        long id = insertTask(alertId, "PENDING", 0, 3, null);
        String tokenA = "worker-A-token";

        // 1. Worker A 领取
        assertEquals(1, inTx(() -> diagnosisRepository.claimPending(id, tokenA, LocalDateTime.now())));
        // 2. 模拟 RUNNING 超时
        jdbc.update("UPDATE diagnosis_results SET updated_at = NOW() - INTERVAL 10 MINUTE WHERE id=?", id);
        LocalDateTime deadline = LocalDateTime.now().minusMinutes(5);
        // 3. 超时恢复：旧 token 失效
        assertEquals(1, inTx(() -> diagnosisRepository.resetStaleRunning(
                id, deadline, LocalDateTime.now(), "timeout reset")), "超时任务应被重置为 PENDING");
        assertNull(jdbc.queryForObject(
                "SELECT claim_token FROM diagnosis_results WHERE id=?", String.class, id), "旧 token 必须失效");

        // 4. Worker B 重新领取
        String tokenB = "worker-B-token";
        assertEquals(1, inTx(() -> diagnosisRepository.claimPending(id, tokenB, LocalDateTime.now())));
        // 5. Worker B 写入 SUCCESS
        assertEquals(1, inTx(() -> diagnosisRepository.completeSuccess(
                id, tokenB, "B-result", "[]", "[]", "[]", "[]", "qwen-plus", false, "[]",
                null, null, 123, LocalDateTime.now())));

        // 6. Worker A 晚返回，使用旧 token 写入 SUCCESS
        int staleRows = inTx(() -> diagnosisRepository.completeSuccess(
                id, tokenA, "A-result", "[]", "[]", "[]", "[]", "qwen-plus", false, "[]",
                null, null, 456, LocalDateTime.now()));

        // 7/8. 旧 Worker 影响 0 行，最终仍是 B 的 SUCCESS
        assertEquals(0, staleRows, "旧 token 写入必须影响 0 行");
        assertEquals("SUCCESS", jdbc.queryForObject(
                "SELECT status FROM diagnosis_results WHERE id=?", String.class, id));
        assertEquals("B-result", jdbc.queryForObject(
                "SELECT conclusion FROM diagnosis_results WHERE id=?", String.class, id));
        assertEquals(2, jdbc.queryForObject(
                "SELECT attempts FROM diagnosis_results WHERE id=?", Integer.class, id));
        assertNull(jdbc.queryForObject(
                "SELECT claim_token FROM diagnosis_results WHERE id=?", String.class, id));
    }

    @Test
    void staleWorkerFailure_cannotTurnSuccessIntoFailed() {
        long alertId = nextAlertId();
        long id = insertTask(alertId, "PENDING", 0, 3, null);
        String tokenA = "worker-A-token";

        assertEquals(1, inTx(() -> diagnosisRepository.claimPending(id, tokenA, LocalDateTime.now())));
        jdbc.update("UPDATE diagnosis_results SET updated_at = NOW() - INTERVAL 10 MINUTE WHERE id=?", id);
        assertEquals(1, inTx(() -> diagnosisRepository.resetStaleRunning(
                id, LocalDateTime.now().minusMinutes(5), LocalDateTime.now(), "timeout reset")));

        String tokenB = "worker-B-token";
        assertEquals(1, inTx(() -> diagnosisRepository.claimPending(id, tokenB, LocalDateTime.now())));
        assertEquals(1, inTx(() -> diagnosisRepository.completeSuccess(
                id, tokenB, "B-result", "[]", "[]", "[]", "[]", "qwen-plus", false, "[]",
                null, null, 100, LocalDateTime.now())));

        // 旧 Worker 失败路径：重试与终态都必须影响 0 行
        int retryRows = inTx(() -> diagnosisRepository.completeFailureRetry(
                id, tokenA, LocalDateTime.now().plusSeconds(30), "timeout", "SocketTimeoutException",
                LocalDateTime.now()));
        int finalRows = inTx(() -> diagnosisRepository.completeFailureFinal(
                id, tokenA, "timeout", "SocketTimeoutException", LocalDateTime.now()));

        assertEquals(0, retryRows);
        assertEquals(0, finalRows);
        assertEquals("SUCCESS", jdbc.queryForObject(
                "SELECT status FROM diagnosis_results WHERE id=?", String.class, id));
        assertEquals("B-result", jdbc.queryForObject(
                "SELECT conclusion FROM diagnosis_results WHERE id=?", String.class, id));
    }

    // =================================================================
    // 测试 5：maxAttempts 闭环
    // =================================================================
    @Test
    void exhaustedPending_cannotBeClaimedAndBecomesFailed() {
        long alertId = nextAlertId();
        long id = insertTask(alertId, "PENDING", 3, 3, null);

        assertEquals(0, inTx(() -> diagnosisRepository.claimPending(id, "t", LocalDateTime.now())),
                "达到上限后不能领取");
        assertEquals(1, inTx(() -> diagnosisRepository.failExhaustedPending(
                id, "max attempts", LocalDateTime.now())));

        assertEquals("FAILED", jdbc.queryForObject(
                "SELECT status FROM diagnosis_results WHERE id=?", String.class, id));
        assertNull(jdbc.queryForObject(
                "SELECT claim_token FROM diagnosis_results WHERE id=?", String.class, id));
        assertEquals(0, inTx(() -> diagnosisRepository.claimPending(id, "t2", LocalDateTime.now())),
                "FAILED 任务不能再次领取");
        assertEquals(3, jdbc.queryForObject(
                "SELECT attempts FROM diagnosis_results WHERE id=?", Integer.class, id),
                "attempts 不得超过 max_attempts");
    }

    @Test
    void exhaustedStaleRunning_becomesFailedInsteadOfReset() {
        long alertId = nextAlertId();
        long id = insertTask(alertId, "RUNNING", 3, 3, "old-token");
        jdbc.update("UPDATE diagnosis_results SET updated_at = NOW() - INTERVAL 10 MINUTE WHERE id=?", id);
        LocalDateTime deadline = LocalDateTime.now().minusMinutes(5);

        assertEquals(1, inTx(() -> diagnosisRepository.failExhaustedStaleRunning(
                id, deadline, "max attempts", LocalDateTime.now())));
        assertEquals(0, inTx(() -> diagnosisRepository.resetStaleRunning(
                id, deadline, LocalDateTime.now(), "timeout reset")),
                "达到上限的超时任务不允许重置");

        assertEquals("FAILED", jdbc.queryForObject(
                "SELECT status FROM diagnosis_results WHERE id=?", String.class, id));
        assertNull(jdbc.queryForObject(
                "SELECT claim_token FROM diagnosis_results WHERE id=?", String.class, id));
    }

    @Test
    void attemptsIncrementOncePerClaim_andNeverExceedMax() {
        long alertId = nextAlertId();
        long id = insertTask(alertId, "PENDING", 2, 3, null);

        assertEquals(1, inTx(() -> diagnosisRepository.claimPending(id, "t1", LocalDateTime.now())));
        assertEquals(3, jdbc.queryForObject(
                "SELECT attempts FROM diagnosis_results WHERE id=?", Integer.class, id));
        assertEquals(0, inTx(() -> diagnosisRepository.claimPending(id, "t2", LocalDateTime.now())),
                "再次领取必须失败");
        assertEquals(3, jdbc.queryForObject(
                "SELECT attempts FROM diagnosis_results WHERE id=?", Integer.class, id),
                "失败的领取不能增加 attempts");
    }

    @Test
    void retryableFailureAtMaxAttempts_fallsBackToFinalFailed() {
        long alertId = nextAlertId();
        long id = insertTask(alertId, "RUNNING", 3, 3, "token-x");

        int retryRows = inTx(() -> diagnosisRepository.completeFailureRetry(
                id, "token-x", LocalDateTime.now().plusSeconds(30), "timeout", "SocketTimeoutException",
                LocalDateTime.now()));
        assertEquals(0, retryRows, "达到上限时不能回到 PENDING");

        int finalRows = inTx(() -> diagnosisRepository.completeFailureFinal(
                id, "token-x", "timeout", "SocketTimeoutException", LocalDateTime.now()));
        assertEquals(1, finalRows);
        assertEquals("FAILED", jdbc.queryForObject(
                "SELECT status FROM diagnosis_results WHERE id=?", String.class, id));
    }

    // =================================================================
    // helpers
    // =================================================================

    private TransactionTemplate txTemplate() {
        return new TransactionTemplate(transactionManager);
    }

    private <T> T inTx(Supplier<T> action) {
        return txTemplate().execute(status -> action.get());
    }

    private long nextAlertId() {
        return ++alertIdSeed;
    }

    private Alert createAlert(String fingerprint) {
        Alert alert = new Alert();
        alert.setFingerprint(fingerprint);
        alert.setName("IT Alert " + fingerprint);
        alert.setSeverity("WARN");
        alert.setStatus("FIRING");
        alert.setSource("TEST");
        alert.setStartedAt(LocalDateTime.now());
        return alertRepository.saveAndFlush(alert);
    }

    private long insertTask(long alertId, String status, int attempts, int maxAttempts, String token) {
        jdbc.update("INSERT INTO diagnosis_results " +
                        "(alert_id, source, status, attempts, max_attempts, claim_token, rag_hit, created_at, updated_at) " +
                        "VALUES (?, 'AUTO', ?, ?, ?, ?, 0, NOW(), NOW())",
                alertId, status, attempts, maxAttempts, token);
        Long id = jdbc.queryForObject(
                "SELECT id FROM diagnosis_results WHERE alert_id=?", Long.class, alertId);
        assertNotNull(id);
        return id;
    }

    private int count(String sql) {
        Integer value = jdbc.queryForObject(sql, Integer.class);
        return value == null ? -1 : value;
    }

    /** 重放生产库的生成列 + 唯一索引（Hibernate 建表不包含该列）。 */
    private void ensureUniqueActiveConstraint() {
        Integer exists = jdbc.queryForObject(
                "SELECT COUNT(*) FROM information_schema.statistics " +
                        "WHERE table_schema = DATABASE() AND table_name='diagnosis_results' " +
                        "AND index_name='uk_diagnosis_alert_active'", Integer.class);
        if (exists != null && exists == 0) {
            jdbc.execute("ALTER TABLE diagnosis_results ADD COLUMN active_flag TINYINT " +
                    "GENERATED ALWAYS AS (CASE WHEN status IN ('PENDING','RUNNING') THEN 1 ELSE NULL END) STORED");
            jdbc.execute("ALTER TABLE diagnosis_results " +
                    "ADD UNIQUE KEY uk_diagnosis_alert_active (alert_id, active_flag)");
        }
    }

    private List<Integer> runConcurrently(Callable<Integer> first, Callable<Integer> second) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        try {
            Future<Integer> f1 = pool.submit(() -> {
                start.await();
                return first.call();
            });
            Future<Integer> f2 = pool.submit(() -> {
                start.await();
                return second.call();
            });
            start.countDown();
            return Arrays.asList(
                    f1.get(30, TimeUnit.SECONDS),
                    f2.get(30, TimeUnit.SECONDS));
        } finally {
            pool.shutdownNow();
        }
    }
}
