package com.aiops.assistant.repository;

import com.aiops.assistant.entity.DiagnosisResult;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

/**
 * diagnosis_results 仓储。
 *
 * <p>任务状态迁移全部使用条件 UPDATE：
 * <ul>
 *   <li>领取：{@code WHERE status='PENDING' AND attempts < max_attempts}</li>
 *   <li>写回：{@code WHERE status='RUNNING' AND claim_token=:token}（fencing）</li>
 *   <li>超时重置：{@code WHERE status='RUNNING' AND updated_at < deadline}</li>
 * </ul>
 * 所有更新语句的返回值为受影响行数，0 行代表未获得执行权 / 已被接管。
 */
public interface DiagnosisResultRepository extends JpaRepository<DiagnosisResult, Long> {

    List<DiagnosisResult> findByAlertIdOrderByCreatedAtDesc(Long alertId);

    Optional<DiagnosisResult> findFirstByAlertIdOrderByCreatedAtDesc(Long alertId);

    /**
     * 告警详情页用的「可见的最新诊断」：可见口径与历史列表一致——
     * {@code creator_id IS NULL}（系统自动诊断）或归属当前用户。
     *
     * <p>不能用 {@link #findFirstByAlertIdOrderByCreatedAtDesc(Long)}：同一告警下
     * 其他用户手动诊断（source=MANUAL，creator_id=他人）不能被当前用户看到，
     * 否则会绕过 {@code DiagnosisService.history} 的可见性规则泄露诊断结论。
     * 用 {@code Pageable} 限定取最新一条。
     */
    @Query("SELECT d FROM DiagnosisResult d WHERE d.alertId = :alertId " +
           "AND (d.creatorId IS NULL OR d.creatorId = :creatorId) " +
           "ORDER BY d.createdAt DESC")
    List<DiagnosisResult> findVisibleByAlertIdOrderByCreatedAtDesc(@Param("alertId") Long alertId,
                                                                  @Param("creatorId") Long creatorId,
                                                                  Pageable pageable);

    /**
     * 可见范围查询：{@code creator_id IS NULL}（Webhook 自动诊断，归系统）或归属当前用户。
     *
     * <p>与 {@code AlertRepository} / {@code IncidentRepository} 的可见性口径保持一致：
     * 系统产生的记录对登录用户可见，他人的私有记录不可见。
     */
    @Query("SELECT d FROM DiagnosisResult d WHERE (d.creatorId IS NULL OR d.creatorId = :creatorId) " +
           "ORDER BY d.createdAt DESC")
    Page<DiagnosisResult> findVisibleByCreatorIdOrderByCreatedAtDesc(@Param("creatorId") Long creatorId,
                                                                    Pageable pageable);

    /** 可见范围查询 + 状态过滤，规则同上。 */
    @Query("SELECT d FROM DiagnosisResult d WHERE (d.creatorId IS NULL OR d.creatorId = :creatorId) " +
           "AND d.status = :status ORDER BY d.createdAt DESC")
    Page<DiagnosisResult> findVisibleByCreatorIdAndStatusOrderByCreatedAtDesc(@Param("creatorId") Long creatorId,
                                                                             @Param("status") String status,
                                                                             Pageable pageable);

    long countByAlertIdAndStatusIn(Long alertId, List<String> statuses);

    Optional<DiagnosisResult> findByAlertIdAndStatusInOrderByCreatedAtDesc(Long alertId, List<String> statuses);

    Optional<DiagnosisResult> findFirstByAlertIdAndStatusInOrderByCreatedAtDesc(Long alertId, List<String> statuses);

    /**
     * 找到 ready-to-run 的任务：指定 status + next_retry_at IS NULL 或 <= now。
     * 用 @Query 替代派生方法名（派生语法对 IS NULL 子句会错误地要求位置参数）。
     */
    @Query("SELECT d FROM DiagnosisResult d WHERE d.status = :status " +
           "AND (d.nextRetryAt IS NULL OR d.nextRetryAt <= :now) " +
           "ORDER BY d.id ASC")
    List<DiagnosisResult> findTop10ByStatusAndNextRetryAtReady(@Param("status") String status,
                                                               @Param("now") LocalDateTime now,
                                                               Pageable pageable);

    /** 查找长时间 RUNNING 的超时任务（用于重置） */
    List<DiagnosisResult> findTop10ByStatusAndUpdatedAtBeforeOrderByIdAsc(
            String status, LocalDateTime deadline);

    // =================================================================
    // 原子领取 / 终态写回（fencing）
    // =================================================================

    /**
     * 原子领取一条 PENDING 任务：仅当状态为 PENDING、未达最大次数、且到达重试时间时成功。
     * 成功后写入新的 claim_token、attempts+1、started_at，并清除旧错误信息。
     *
     * @return 1 表示领取成功；0 表示不可领取（已被占用 / 次数耗尽 / 未到重试时间）
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DiagnosisResult d SET d.status = 'RUNNING', d.claimToken = :token, " +
           "d.attempts = d.attempts + 1, d.startedAt = :now, d.endedAt = NULL, " +
           "d.errorMessage = NULL, d.errorCode = NULL " +
           "WHERE d.id = :id AND d.status = 'PENDING' AND d.attempts < d.maxAttempts " +
           "AND (d.nextRetryAt IS NULL OR d.nextRetryAt <= :now)")
    int claimPending(@Param("id") Long id,
                     @Param("token") String token,
                     @Param("now") LocalDateTime now);

    /**
     * 将已耗尽次数的 PENDING 任务置为 FAILED（不再执行）。
     *
     * @return 1 表示已标记；0 表示不满足条件
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DiagnosisResult d SET d.status = 'FAILED', d.claimToken = NULL, " +
           "d.nextRetryAt = NULL, " +
           "d.errorCode = 'MAX_ATTEMPTS', d.errorMessage = :message, d.endedAt = :now " +
           "WHERE d.id = :id AND d.status = 'PENDING' AND d.attempts >= d.maxAttempts")
    int failExhaustedPending(@Param("id") Long id,
                             @Param("message") String message,
                             @Param("now") LocalDateTime now);

    /**
     * 将 RUNNING 超时任务重置为 PENDING（旧 token 失效），并设置退避后的下次重试时间。
     * 仅当 attempts 仍小于 max_attempts 时执行。
     *
     * @return 1 表示已重置；0 表示不满足条件（状态已变 / 未超时 / 次数耗尽）
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DiagnosisResult d SET d.status = 'PENDING', d.claimToken = NULL, " +
           "d.nextRetryAt = :nextRetryAt, d.errorCode = 'TIMEOUT', " +
           "d.errorMessage = :message, d.endedAt = NULL " +
           "WHERE d.id = :id AND d.status = 'RUNNING' AND d.updatedAt < :deadline " +
           "AND d.attempts < d.maxAttempts")
    int resetStaleRunning(@Param("id") Long id,
                          @Param("deadline") LocalDateTime deadline,
                          @Param("nextRetryAt") LocalDateTime nextRetryAt,
                          @Param("message") String message);

    /**
     * 将已耗尽次数的 RUNNING 超时任务置为 FAILED（旧 token 失效）。
     *
     * @return 1 表示已标记；0 表示不满足条件
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DiagnosisResult d SET d.status = 'FAILED', d.claimToken = NULL, " +
           "d.nextRetryAt = NULL, " +
           "d.errorCode = 'MAX_ATTEMPTS', d.errorMessage = :message, d.endedAt = :now " +
           "WHERE d.id = :id AND d.status = 'RUNNING' AND d.updatedAt < :deadline " +
           "AND d.attempts >= d.maxAttempts")
    int failExhaustedStaleRunning(@Param("id") Long id,
                                  @Param("deadline") LocalDateTime deadline,
                                  @Param("message") String message,
                                  @Param("now") LocalDateTime now);

    /**
     * 成功写回：仅当仍是本次 Worker 持有的 RUNNING（token 匹配）时生效。
     *
     * @return 1 表示已保存；0 表示 token 失效 / 已被接管 —— 调用方必须丢弃结果
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DiagnosisResult d SET d.status = 'SUCCESS', d.claimToken = NULL, " +
           "d.conclusion = :conclusion, d.possibleCauses = :possibleCauses, d.evidence = :evidence, " +
           "d.steps = :steps, d.suggestions = :suggestions, d.model = :model, d.ragHit = :ragHit, " +
           "d.ragRefs = :ragRefs, d.promptTokens = :promptTokens, d.completionTokens = :completionTokens, " +
           "d.durationMs = :durationMs, d.errorMessage = NULL, d.errorCode = NULL, " +
           "d.nextRetryAt = NULL, d.endedAt = :now " +
           "WHERE d.id = :id AND d.status = 'RUNNING' AND d.claimToken = :token")
    int completeSuccess(@Param("id") Long id,
                        @Param("token") String token,
                        @Param("conclusion") String conclusion,
                        @Param("possibleCauses") String possibleCauses,
                        @Param("evidence") String evidence,
                        @Param("steps") String steps,
                        @Param("suggestions") String suggestions,
                        @Param("model") String model,
                        @Param("ragHit") Boolean ragHit,
                        @Param("ragRefs") String ragRefs,
                        @Param("promptTokens") Integer promptTokens,
                        @Param("completionTokens") Integer completionTokens,
                        @Param("durationMs") Integer durationMs,
                        @Param("now") LocalDateTime now);

    /**
     * 可重试失败写回：仅当 token 匹配、状态为 RUNNING 且 attempts 未达上限时回到 PENDING。
     *
     * @return 1 表示已回到 PENDING；0 表示 token 失效或已达上限（调用方应尝试终态失败）
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DiagnosisResult d SET d.status = 'PENDING', d.claimToken = NULL, " +
           "d.nextRetryAt = :nextRetryAt, d.errorMessage = :message, d.errorCode = :errorCode, " +
           "d.endedAt = :now " +
           "WHERE d.id = :id AND d.status = 'RUNNING' AND d.claimToken = :token " +
           "AND d.attempts < d.maxAttempts")
    int completeFailureRetry(@Param("id") Long id,
                             @Param("token") String token,
                             @Param("nextRetryAt") LocalDateTime nextRetryAt,
                             @Param("message") String message,
                             @Param("errorCode") String errorCode,
                             @Param("now") LocalDateTime now);

    /**
     * 终态失败写回：仅当 token 匹配且状态为 RUNNING 时生效。
     *
     * <p>同时清空 {@code next_retry_at}：任务已终结，残留的下次重试时间只会让运维看日志时误判
     * "还要再试一次"（历史缺陷，2026-12-18 修）。
     *
     * @return 1 表示已置 FAILED；0 表示 token 失效 / 已被接管
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE DiagnosisResult d SET d.status = 'FAILED', d.claimToken = NULL, " +
           "d.nextRetryAt = NULL, " +
           "d.errorMessage = :message, d.errorCode = :errorCode, d.endedAt = :now " +
           "WHERE d.id = :id AND d.status = 'RUNNING' AND d.claimToken = :token")
    int completeFailureFinal(@Param("id") Long id,
                             @Param("token") String token,
                             @Param("message") String message,
                             @Param("errorCode") String errorCode,
                             @Param("now") LocalDateTime now);

    // =================================================================
    // 自动 / 手动任务创建（依赖 uk_diagnosis_alert_active 唯一约束）
    // =================================================================

    /**
     * 原子创建 PENDING 任务（仅在不存在活跃任务时）。
     *
     * <p>使用 {@code ON DUPLICATE KEY UPDATE id = id} 而非 {@code INSERT IGNORE}：
     * 唯一键冲突（同 alert 已有 PENDING/RUNNING）时执行 no-op 更新并保留原任务，
     * NOT NULL 违规、字段越界、数据截断等真实数据库错误则抛出异常，不会被静默吞掉。
     *
     * <p>返回值语义：MySQL Connector/J 默认 {@code useAffectedRows=false}（CLIENT_FOUND_ROWS），
     * “重复无变更”的 no-op 更新同样可能返回 1，因此返回值 <b>不能</b> 可靠区分新建与复用；
     * 调用方应使用中性措辞（“创建或复用”），不得依据该返回值做业务分支。
     *
     * @return 数据库驱动报告的受影响行数，仅用于兼容调用方，不能据此判断新建 / 复用；真实错误抛异常
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = "INSERT INTO diagnosis_results " +
                   "(alert_id, creator_id, source, status, attempts, max_attempts, rag_hit) " +
                   "VALUES (:alertId, :creatorId, :source, 'PENDING', 0, :maxAttempts, 0) " +
                   "ON DUPLICATE KEY UPDATE id = id",
           nativeQuery = true)
    int insertPendingIfAbsent(@Param("alertId") Long alertId,
                              @Param("creatorId") Long creatorId,
                              @Param("source") String source,
                              @Param("maxAttempts") int maxAttempts);
}
