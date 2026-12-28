package com.aiops.assistant.integration;

import com.aiops.assistant.config.JwtUtil;
import com.aiops.assistant.entity.Alert;
import com.aiops.assistant.entity.Incident;
import com.aiops.assistant.event.AlertFiringEvent;
import com.aiops.assistant.event.AlertResolvedEvent;
import com.aiops.assistant.event.IncidentEventListener;
import com.aiops.assistant.repository.AlertIncidentRepository;
import com.aiops.assistant.repository.AlertRepository;
import com.aiops.assistant.repository.DiagnosisResultRepository;
import com.aiops.assistant.repository.IncidentRepository;
import com.aiops.assistant.service.IncidentService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.jdbc.AutoConfigureTestDatabase;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 升级验收 —— 真实 MySQL 8 + 完整 Spring 上下文（真实 SecurityFilterChain / CORS / JPA / 事务 / 异步事件）。
 *
 * <p>HTTP 请求用最原始的 socket 客户端发出，而不是 RestTemplate：JDK 的 HttpURLConnection
 * 会丢弃 {@code Origin} 等受限请求头、并在 401 时抛 HttpRetryException，无法用来验证 CORS 语义。
 *
 * <p>覆盖四类 P0/P1 修复的端到端证据：
 * <ol>
 *   <li>CORS：恶意 Origin 预检被拒且无 ACAO；合法 Origin 通过且 ACAO 唯一等于来源。</li>
 *   <li>manualDiagnose 归属校验：未登录 401 / 告警不存在 404 / 越权 404 / 本人 200 / 系统告警可诊断。</li>
 *   <li>Webhook 批处理：超长字段截断、非法条目被隔离、其余条目真实落库、响应 200 partial。</li>
 *   <li>Incident：resolved→firing 重新打开、重复事件幂等、人工 resolvedBy 不被覆写、事件在提交后异步聚合。</li>
 * </ol>
 *
 * <p>运行方式（必须指向独立 MySQL 实例，禁止开发库）：
 * <pre>
 *   mvn -B -ntp verify -Dit.mysql.url="jdbc:mysql://127.0.0.1:33306/aiops_it?useSSL=false&amp;allowPublicKeyRetrieval=true&amp;serverTimezone=Asia/Shanghai"
 *       -Dit.mysql.username=it_user -Dit.mysql.password=it_pass
 * </pre>
 *
 * <p>不使用 Mockito 模拟数据库：所有断言都读真实表。唯一被替换的是 AI 执行线程池
 * （避免测试触发真实 DashScope 调用），它不参与任何数据库语义。
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "spring.jpa.hibernate.ddl-auto=create-drop",
                "spring.jpa.properties.hibernate.dialect=org.hibernate.dialect.MySQL8Dialect",
                "spring.main.allow-bean-definition-overriding=true",
                "aiops.diagnosis.recovery-scan-ms=3600000",
                "aiops.rag.recovery-scan-ms=3600000",
                "aiops.incident.reconcile-initial-delay-ms=3600000",
                "aiops.incident.reconcile-interval-ms=3600000"
        })
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
class UpgradeAcceptanceMySqlIT {

    private static final String IT_URL = resolve("it.mysql.url", "IT_MYSQL_URL", null);
    private static final String IT_USERNAME = resolve("it.mysql.username", "IT_MYSQL_USERNAME", "it_user");
    private static final String IT_PASSWORD = resolve("it.mysql.password", "IT_MYSQL_PASSWORD", "it_pass");
    /** Base64("0123456789abcdef0123456789abcdef") = 32 字节，仅用于测试。 */
    private static final String TEST_JWT_SECRET = "MDEyMzQ1Njc4OWFiY2RlZjAxMjM0NTY3ODlhYmNkZWY=";
    private static final String TEST_WEBHOOK_SECRET = "it-only-webhook-secret";
    private static final String LOCAL_ORIGIN = "http://localhost:5173";

    private static String resolve(String systemProperty, String env, String defaultValue) {
        String value = System.getProperty(systemProperty);
        if (value == null || value.trim().isEmpty()) {
            value = System.getenv(env);
        }
        return (value == null || value.trim().isEmpty()) ? defaultValue : value;
    }

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {        if (IT_URL == null || IT_URL.trim().isEmpty()) {
            throw new IllegalStateException(
                    "缺少 -Dit.mysql.url：本集成测试要求独立 MySQL 实例，禁止使用开发数据库");
        }
        registry.add("spring.datasource.url", () -> IT_URL);
        registry.add("spring.datasource.username", () -> IT_USERNAME);
        registry.add("spring.datasource.password", () -> IT_PASSWORD);
        registry.add("aiops.security.jwt.secret", () -> TEST_JWT_SECRET);
        registry.add("aiops.webhook.secret", () -> TEST_WEBHOOK_SECRET);
        registry.add("aiops.ai.api-key", () -> "");
        registry.add("aiops.ai.base-url", () -> "http://127.0.0.1:1/never-called");
        registry.add("aiops.ai.connect-timeout", () -> "500");
        registry.add("aiops.ai.read-timeout", () -> "500");
    }

    /** 只替换 AI 执行线程池（丢弃任务），数据库、安全链、事务、事件全链路真实。 */
    @TestConfiguration
    static class NoopDiagnosisExecutorConfig {
        @Bean(name = "diagnosisExecutor")
        @Primary
        public Executor noopDiagnosisExecutor() {
            return new Executor() {
                @Override
                public void execute(Runnable command) {
                    // 测试中不执行真实 AI 诊断，保证诊断行停留在 PENDING 可断言
                }
            };
        }
    }

    @LocalServerPort
    private int port;
    @Autowired
    private JwtUtil jwtUtil;
    @Autowired
    private AlertRepository alertRepository;
    @Autowired
    private IncidentRepository incidentRepository;
    @Autowired
    private AlertIncidentRepository alertIncidentRepository;
    @Autowired
    private DiagnosisResultRepository diagnosisResultRepository;
    @Autowired
    private IncidentService incidentService;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private ObjectMapper objectMapper;

    // =================================================================
    // 1. CORS：真实 HTTP + 完整 Filter 链
    // =================================================================

    @Test
    void cors_preflightFromForeignOriginIsRejectedWithoutAcao() throws Exception {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Origin", "https://evil.example.com");
        headers.put("Access-Control-Request-Method", "GET");
        headers.put("Access-Control-Request-Headers", "authorization");

        Resp response = http("OPTIONS", "/api/health", headers, null);

        assertEquals(403, response.status, "恶意 Origin 的预检必须被拒");
        assertNull(response.first("access-control-allow-origin"));
        assertNull(response.first("access-control-allow-credentials"));
    }

    @Test
    void cors_preflightFromAllowedOriginReturnsSingleExactAcao() throws Exception {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Origin", LOCAL_ORIGIN);
        headers.put("Access-Control-Request-Method", "GET");
        headers.put("Access-Control-Request-Headers", "authorization");

        Resp response = http("OPTIONS", "/api/health", headers, null);

        assertEquals(200, response.status);
        List<String> acao = response.all("access-control-allow-origin");
        assertNotNull(acao, "合法 Origin 必须返回 ACAO");
        assertEquals(1, acao.size(), "ACAO 必须唯一，不能出现重复头");
        assertEquals(LOCAL_ORIGIN, acao.get(0), "ACAO 必须精确回显请求来源，不能是通配 *");
        assertEquals("true", response.first("access-control-allow-credentials"));
    }

    @Test
    void cors_simpleRequestFromForeignOriginGetsNoAcao() throws Exception {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Origin", "https://evil.example.com");

        Resp response = http("GET", "/api/health", headers, null);

        // 非预检请求带非法 Origin 时，Spring 的 DefaultCorsProcessor 直接 403 拒绝且不下发 ACAO
        assertEquals(403, response.status);
        assertNull(response.first("access-control-allow-origin"));
    }

    @Test
    void cors_simpleRequestFromAllowedOriginEchoesOrigin() throws Exception {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Origin", LOCAL_ORIGIN);

        Resp response = http("GET", "/api/health", headers, null);

        assertEquals(200, response.status);
        assertEquals(LOCAL_ORIGIN, response.first("access-control-allow-origin"));
    }

    @Test
    void prometheusEndpointReturnsRealScrapeWithoutToken() throws Exception {
        Resp response = http("GET", "/actuator/prometheus", null, null);

        assertEquals(200, response.status, response.body);
        assertNotNull(response.first("content-type"));
        assertTrue(response.first("content-type").startsWith("text/plain"),
                "Prometheus 抓取端点必须返回文本 exposition 格式");
        assertTrue(response.body.contains("# HELP"), "抓取响应缺少 HELP 段");
        assertTrue(response.body.contains("# TYPE"), "抓取响应缺少 TYPE 段");
        assertTrue(response.body.contains("jvm_memory_used_bytes"), "抓取响应缺少 JVM 内存指标");
    }

    // =================================================================
    // 2. manualDiagnose 归属校验（真实 HTTP + 真实 JWT + 真实 DB）
    // =================================================================

    @Test
    void manualDiagnoseWithoutTokenIs401() throws Exception {
        Alert alert = privateAlert("fp-idor-anon", 9001L);

        Resp response = http("POST", "/api/alerts/" + alert.getId() + "/diagnose", null, "{}");

        assertEquals(401, response.status);
        assertEquals(0, countDiagnoses(alert.getId()));
    }

    @Test
    void manualDiagnoseForMissingAlertIs404() throws Exception {
        long missingId = 987654321L;

        Resp response = http("POST", "/api/alerts/" + missingId + "/diagnose",
                authHeadersFor("idor_missing"), "{}");

        assertEquals(404, response.status, response.body);
    }

    @Test
    void manualDiagnoseByAnotherUserIs404AndCreatesNoTask() throws Exception {
        long ownerId = user("idor_owner");
        Map<String, String> intruderHeaders = authHeadersFor("idor_intruder");
        Alert ownerAlert = privateAlert("fp-idor-owner", ownerId);

        Resp response = http("POST", "/api/alerts/" + ownerAlert.getId() + "/diagnose",
                intruderHeaders, "{}");

        assertEquals(404, response.status, "越权访问必须返回 404，不泄露资源是否存在: " + response.body);
        assertEquals(0, countDiagnoses(ownerAlert.getId()), "越权请求不得创建任何诊断任务");
    }

    @Test
    void manualDiagnoseByOwnerCreatesManualPendingTask() throws Exception {
        String[] ownerAccount = register("idor_self");
        long ownerId = Long.parseLong(ownerAccount[0]);
        Alert ownAlert = privateAlert("fp-idor-self", ownerId);

        Resp response = http("POST", "/api/alerts/" + ownAlert.getId() + "/diagnose",
                tokenFor(ownerAccount), "{}");

        assertEquals(200, response.status, response.body);
        assertEquals(1, countDiagnoses(ownAlert.getId()));
        String creator = jdbc.queryForObject(
                "SELECT creator_id FROM diagnosis_results WHERE alert_id = ?", String.class, ownAlert.getId());
        assertEquals(String.valueOf(ownerId), creator);
    }

    @Test
    void manualDiagnoseOnSystemAlertIsAllowedForAnyUser() throws Exception {
        String[] requesterAccount = register("idor_system");
        long requesterId = Long.parseLong(requesterAccount[0]);
        Alert systemAlert = new Alert();
        systemAlert.setFingerprint("fp-idor-system");
        systemAlert.setName("SystemAlert");
        systemAlert.setSeverity("WARN");
        systemAlert.setStatus("FIRING");
        systemAlert.setSource("ALERTMANAGER");
        systemAlert.setCreatorId(null);
        systemAlert = alertRepository.saveAndFlush(systemAlert);

        Resp response = http("POST", "/api/alerts/" + systemAlert.getId() + "/diagnose",
                tokenFor(requesterAccount), "{}");

        assertEquals(200, response.status, response.body);
        assertEquals(1, countDiagnoses(systemAlert.getId()));
    }

    // =================================================================
    // 3. Webhook 批处理：坏数据隔离 + 超长截断 + 响应语义
    // =================================================================

    @Test
    void webhook_badItemIsIsolatedAndOtherItemsPersistInRealDatabase() throws Exception {
        String goodA = "fp-batch-a";
        String goodB = "fp-batch-b";
        String longFingerprint = repeat('f', 200);
        String hugeMessage = repeat('m', 2000);

        String body = "{\"status\":\"firing\",\"alerts\":["
                + item("firing", goodA, "CPUHigh", hugeMessage) + ","
                + item("firing", longFingerprint, "BadFingerprint", "x") + ","
                + item("firing", goodB, "MemHigh", "mem high") + "]}";

        Resp response = postWebhook(body);

        assertEquals(200, response.status, "部分失败必须是 200 partial，不能整批 500: " + response.body);
        JsonNode json = readJson(response.body);
        assertEquals("partial", json.path("status").asText(), response.body);
        assertEquals(3, json.path("received").asInt(), response.body);
        assertEquals(2, json.path("accepted").asInt(), "两条合法告警必须被接收: " + response.body);
        assertEquals(1, json.path("rejected").asInt(), response.body);
        assertEquals(1, json.path("failures").get(0).path("index").asInt(), response.body);
        assertFalse(json.path("failures").get(0).path("retryable").asBoolean(),
                "超长 fingerprint 属永久性错误，不能要求 Alertmanager 重投: " + response.body);

        Alert a = alertByFingerprint(goodA);
        assertNotNull(a, "第 1 条合法告警必须落库（证明坏数据没有毒化整批事务）");
        assertEquals(1024, a.getMessage().length(), "message 必须截断到列宽 1024");

        Alert b = alertByFingerprint(goodB);
        assertNotNull(b, "第 3 条合法告警必须落库（证明失败条目之后的条目继续处理）");

        assertNull(alertByFingerprint(longFingerprint), "非法 fingerprint 不得以截断形式入库");
    }

    @Test
    void webhook_allValidBatchReturnsOk() throws Exception {
        String body = "{\"status\":\"firing\",\"alerts\":["
                + item("firing", "fp-batch-ok", "CPUHigh", "cpu high") + "]}";

        Resp response = postWebhook(body);

        assertEquals(200, response.status, response.body);
        JsonNode json = readJson(response.body);
        assertEquals("ok", json.path("status").asText(), response.body);
        assertEquals(0, json.path("rejected").asInt(), response.body);
        assertNotNull(alertByFingerprint("fp-batch-ok"));
    }

    @Test
    void webhook_missingSignatureIsRejected() throws Exception {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json");

        Resp response = http("POST", "/api/webhook/alertmanager", headers, "{}");

        assertEquals(403, response.status);
    }

    @Test
    void webhook_wrongSignatureIsRejected() throws Exception {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json");
        headers.put("X-Signature", "sha256=" + repeat('0', 64));

        Resp response = http("POST", "/api/webhook/alertmanager", headers, "{}");

        assertEquals(403, response.status);
    }

    // =================================================================
    // 4. Incident：重开 / 幂等 / 人工操作人保护 / 提交后异步处理
    // =================================================================

    @Test
    void incident_reopensOnFlappingAndIsIdempotentOnRepeatedEvents() {
        Alert alert = alertRepository.saveAndFlush(firingAlert("fp-inc-flap", "it-svc-flap"));

        incidentService.onAlertFiring(alert.getId());
        Long incidentId = alertIncidentRepository.findIncidentIdByAlertId(alert.getId()).orElse(null);
        assertNotNull(incidentId, "首次 firing 必须建立 Incident 关联");
        assertEquals("OPEN", incidentRepository.findById(incidentId).get().getStatus());

        // 重复投递同一 firing 事件：不得产生第二个 Incident
        incidentService.onAlertFiring(alert.getId());
        assertEquals(1, openIncidentsOfService("it-svc-flap").size(),
                "重复 firing 事件必须幂等，不能重复建 Incident");
        assertEquals(incidentId, alertIncidentRepository.findIncidentIdByAlertId(alert.getId()).get());

        // 恢复：Incident 自动关闭，resolved_by 为空表示系统关闭
        alert.setStatus("RESOLVED");
        alertRepository.saveAndFlush(alert);
        incidentService.onAlertResolved(alert.getId());
        Incident closed = incidentRepository.findById(incidentId).get();
        assertEquals("RESOLVED", closed.getStatus());
        assertNull(closed.getResolvedBy());

        // 再次 firing：必须重新打开同一个 Incident，而不是永久挂在已关闭的事件上
        alert.setStatus("FIRING");
        alert.setFiredAt(LocalDateTime.now());
        alertRepository.saveAndFlush(alert);
        incidentService.onAlertFiring(alert.getId());

        Incident reopened = incidentRepository.findById(incidentId).get();
        assertEquals("OPEN", reopened.getStatus(), "resolved→firing 必须重新打开 Incident");
        assertNull(reopened.getResolvedAt());
        assertEquals(1, openIncidentsOfService("it-svc-flap").size(), "重开不能产生重复 Incident");
    }

    @Test
    void incident_humanResolvedByIsNotOverwrittenByLaterResolvedEvent() throws Exception {
        long resolverId = user("inc_resolver");
        Alert alert = alertRepository.saveAndFlush(firingAlert("fp-inc-operator", "it-svc-operator"));
        incidentService.onAlertFiring(alert.getId());
        Long incidentId = alertIncidentRepository.findIncidentIdByAlertId(alert.getId()).get();

        incidentService.resolve(incidentId, resolverId);
        assertEquals(Long.valueOf(resolverId),
                incidentRepository.findById(incidentId).get().getResolvedBy());

        alert.setStatus("RESOLVED");
        alertRepository.saveAndFlush(alert);
        incidentService.onAlertResolved(alert.getId());

        Incident afterEvent = incidentRepository.findById(incidentId).get();
        assertEquals("RESOLVED", afterEvent.getStatus());
        assertEquals(Long.valueOf(resolverId), afterEvent.getResolvedBy(),
                "人工 resolve 的操作人不得被后续恢复事件覆写为 null");
    }

    @Test
    void incident_eventsAreDeclaredAsAfterCommit() throws Exception {
        Method firing = IncidentEventListener.class.getMethod("onAlertFiringEvent", AlertFiringEvent.class);
        Method resolved = IncidentEventListener.class.getMethod("onAlertResolvedEvent", AlertResolvedEvent.class);

        TransactionalEventListener firingAnnotation = firing.getAnnotation(TransactionalEventListener.class);
        TransactionalEventListener resolvedAnnotation = resolved.getAnnotation(TransactionalEventListener.class);

        assertNotNull(firingAnnotation);
        assertNotNull(resolvedAnnotation);
        assertEquals(TransactionPhase.AFTER_COMMIT, firingAnnotation.phase());
        assertEquals(TransactionPhase.AFTER_COMMIT, resolvedAnnotation.phase());
    }

    @Test
    void incident_isCreatedByAsyncEventProcessingAfterWebhookCommit() throws Exception {
        // 收到 HTTP 200 说明事务已提交；此时才允许异步监听器做聚合
        Resp response = postWebhook("{\"status\":\"firing\",\"alerts\":["
                + item("firing", "fp-inc-async", "AsyncHigh", "async") + "]}");
        assertEquals(200, response.status, response.body);

        Alert alert = alertByFingerprint("fp-inc-async");
        assertNotNull(alert, "webhook 告警必须落库: " + response.body);

        Long incidentId = null;
        for (int i = 0; i < 50 && incidentId == null; i++) {
            incidentId = alertIncidentRepository.findIncidentIdByAlertId(alert.getId()).orElse(null);
            if (incidentId == null) {
                Thread.sleep(100L);
            }
        }
        assertNotNull(incidentId, "提交后异步监听器必须完成 Incident 聚合");
    }

    // =================================================================
    // 原始 socket HTTP 客户端
    // =================================================================

    static final class Resp {
        int status;
        String body = "";
        final Map<String, List<String>> headerMap = new LinkedHashMap<String, List<String>>();

        List<String> all(String name) {
            return headerMap.get(name.toLowerCase(Locale.ROOT));
        }

        String first(String name) {
            List<String> values = all(name);
            return values == null || values.isEmpty() ? null : values.get(0);
        }
    }

    private Resp http(String method, String path, Map<String, String> headers, String body) throws Exception {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress("127.0.0.1", port), 5000);
            socket.setSoTimeout(30000);

            byte[] bodyBytes = body == null ? new byte[0] : body.getBytes(StandardCharsets.UTF_8);
            StringBuilder head = new StringBuilder();
            head.append(method).append(' ').append(path).append(" HTTP/1.1\r\n");
            head.append("Host: 127.0.0.1:").append(port).append("\r\n");
            head.append("Connection: close\r\n");
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    head.append(entry.getKey()).append(": ").append(entry.getValue()).append("\r\n");
                }
            }
            if (body != null) {
                head.append("Content-Length: ").append(bodyBytes.length).append("\r\n");
            }
            head.append("\r\n");

            OutputStream out = socket.getOutputStream();
            out.write(head.toString().getBytes(StandardCharsets.UTF_8));
            if (body != null) {
                out.write(bodyBytes);
            }
            out.flush();

            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            InputStream in = socket.getInputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            return parse(new String(buffer.toByteArray(), StandardCharsets.UTF_8));
        } finally {
            socket.close();
        }
    }

    private static Resp parse(String raw) {
        Resp resp = new Resp();
        int headerEnd = raw.indexOf("\r\n\r\n");
        String head = headerEnd < 0 ? raw : raw.substring(0, headerEnd);
        String bodyPart = headerEnd < 0 ? "" : raw.substring(headerEnd + 4);

        String[] lines = head.split("\r\n");
        String statusLine = lines.length > 0 ? lines[0] : "";
        String[] statusTokens = statusLine.split(" ");
        resp.status = statusTokens.length > 1 ? Integer.parseInt(statusTokens[1]) : -1;

        for (int i = 1; i < lines.length; i++) {
            int colon = lines[i].indexOf(':');
            if (colon <= 0) {
                continue;
            }
            String name = lines[i].substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = lines[i].substring(colon + 1).trim();
            List<String> values = resp.headerMap.get(name);
            if (values == null) {
                values = new ArrayList<String>();
                resp.headerMap.put(name, values);
            }
            values.add(value);
        }

        String transferEncoding = resp.first("transfer-encoding");
        if (transferEncoding != null && transferEncoding.toLowerCase(Locale.ROOT).contains("chunked")) {
            resp.body = dechunk(bodyPart);
        } else {
            resp.body = bodyPart;
        }
        return resp;
    }

    private static String dechunk(String chunked) {
        StringBuilder sb = new StringBuilder();
        int cursor = 0;
        while (cursor < chunked.length()) {
            int lineEnd = chunked.indexOf("\r\n", cursor);
            if (lineEnd < 0) {
                break;
            }
            int size = Integer.parseInt(chunked.substring(cursor, lineEnd).trim(), 16);
            if (size == 0) {
                break;
            }
            int start = lineEnd + 2;
            sb.append(chunked, start, Math.min(start + size, chunked.length()));
            cursor = start + size + 2;
        }
        return sb.toString();
    }

    // =================================================================
    // helpers
    // =================================================================

    /** 注册真实用户，返回 [id, username]。 */
    private String[] register(String username) throws Exception {
        String body = "{\"username\":\"" + username + "\",\"password\":\"ItPassw0rd!\"}";
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json");

        Resp response = http("POST", "/api/auth/register", headers, body);
        JsonNode json = readJson(response.body);
        long id = json.path("data").path("id").asLong();
        String registered = json.path("data").path("username").asText();
        assertTrue(id > 0, "注册必须返回用户 id: status=" + response.status + " body=" + response.body);
        return new String[]{String.valueOf(id), registered};
    }

    private long user(String username) throws Exception {
        return Long.parseLong(register(username)[0]);
    }

    /** JWT 的 subject 必须是真实存在的用户名（JwtAuthFilter 会按 subject 查库）。 */
    private Map<String, String> authHeadersFor(String username) throws Exception {
        return tokenFor(register(username));
    }

    private Map<String, String> tokenFor(String[] account) {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Authorization", "Bearer "
                + jwtUtil.generateToken(Long.parseLong(account[0]), account[1]));
        headers.put("Content-Type", "application/json");
        return headers;
    }

    private Alert privateAlert(String fingerprint, long creatorId) {
        Alert alert = new Alert();
        alert.setFingerprint(fingerprint);
        alert.setName("PrivateAlert-" + fingerprint);
        alert.setSeverity("MAJOR");
        alert.setStatus("FIRING");
        alert.setSource("MANUAL");
        alert.setCreatorId(creatorId);
        return alertRepository.saveAndFlush(alert);
    }

    private Alert firingAlert(String fingerprint, String service) {
        Alert alert = new Alert();
        alert.setFingerprint(fingerprint);
        alert.setName("Alert-" + fingerprint);
        alert.setSeverity("CRITICAL");
        alert.setStatus("FIRING");
        alert.setSource("ALERTMANAGER");
        alert.setService(service);
        alert.setStartedAt(LocalDateTime.now().minusMinutes(1));
        alert.setFiredAt(LocalDateTime.now());
        return alert;
    }

    /** 只读查询（findByFingerprintForUpdate 带悲观锁，必须在事务内，故断言走 JDBC）。 */
    private Alert alertByFingerprint(String fingerprint) {
        List<Alert> found = alertRepository.findAll().stream()
                .filter(a -> fingerprint.equals(a.getFingerprint()))
                .collect(java.util.stream.Collectors.toList());
        return found.isEmpty() ? null : found.get(0);
    }

    private List<Incident> openIncidentsOfService(String service) {
        return incidentRepository.findOpenByServiceAndWindow(1L,
                Arrays.asList("OPEN", "INVESTIGATING"), service, LocalDateTime.now().minusMinutes(30));
    }

    private int countDiagnoses(Long alertId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM diagnosis_results WHERE alert_id = ?", Integer.class, alertId);
        return count == null ? 0 : count;
    }

    private Resp postWebhook(String body) throws Exception {
        Map<String, String> headers = new LinkedHashMap<String, String>();
        headers.put("Content-Type", "application/json");
        headers.put("X-Signature", hmac(body));
        return http("POST", "/api/webhook/alertmanager", headers, body);
    }

    private static String hmac(String body) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(TEST_WEBHOOK_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] digest = mac.doFinal(body.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder("sha256=");
            for (byte b : digest) {
                sb.append(String.format("%02x", b & 0xff));
            }
            return sb.toString();
        } catch (Exception ex) {
            throw new IllegalStateException("HMAC 计算失败", ex);
        }
    }

    private static String item(String status, String fingerprint, String name, String description) {
        return "{\"status\":\"" + status + "\",\"fingerprint\":\"" + fingerprint + "\","
                + "\"labels\":{\"alertname\":\"" + name + "\"},"
                + "\"annotations\":{\"description\":\"" + description + "\"}}";
    }

    private JsonNode readJson(String body) throws Exception {
        return objectMapper.readTree(body);
    }

    private static String repeat(char c, int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            sb.append(c);
        }
        return sb.toString();
    }
}
