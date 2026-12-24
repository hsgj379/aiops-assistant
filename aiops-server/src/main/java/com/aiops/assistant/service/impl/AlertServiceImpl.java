package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.ConflictException;
import com.aiops.assistant.common.HashUtils;
import com.aiops.assistant.common.NotFoundException;
import com.aiops.assistant.config.DiagnosisProperties;
import com.aiops.assistant.dto.AlertResponse;
import com.aiops.assistant.dto.AlertStatsResponse;
import com.aiops.assistant.dto.AlertmanagerWebhookPayload;
import com.aiops.assistant.dto.WebhookIngestResult;
import com.aiops.assistant.entity.Alert;
import com.aiops.assistant.event.AlertFiringEvent;
import com.aiops.assistant.event.AlertResolvedEvent;
import com.aiops.assistant.repository.AlertRepository;
import com.aiops.assistant.repository.DiagnosisResultRepository;
import com.aiops.assistant.service.AlertService;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 告警 webhook 接入与幂等处理实现。
 *
 * 同一事务内完成 Alert 幂等 upsert 与 AUTO 诊断 PENDING 记录的落库（插入不存在时），
 * 之后通过 Spring Event 在事务提交后异步唤醒诊断 Worker 与 Incident 聚合，
 * 保证 AlertService 与下游模块解耦，同时避免提交后事件丢失导致诊断不被创建。
 */
@Service
public class AlertServiceImpl implements AlertService {

    private static final Logger log = LoggerFactory.getLogger(AlertServiceImpl.class);

    private static final String SEV_CRITICAL = "CRITICAL";
    private static final String SEV_MAJOR = "MAJOR";
    private static final String SEV_MINOR = "MINOR";
    private static final String SEV_WARN = "WARN";
    private static final String SEV_INFO = "INFO";

    /**
     * 优先级数值越大越严重。用于 severity 升级比较（CRITICAL > MAJOR > MINOR > WARN > INFO）。
     */
    private static final Map<String, Integer> SEVERITY_RANK = buildSeverityRank();

    // ===== 列宽常量：必须与 Alert 实体的 @Column(length) 以及 sql/schema.sql 保持一致 =====
    static final int COL_FINGERPRINT = 64;
    static final int COL_NAME = 256;
    static final int COL_SEVERITY = 16;
    static final int COL_SERVICE = 128;
    static final int COL_TARGET = 256;
    static final int COL_MESSAGE = 1024;
    static final int COL_RULE_ID = 64;
    static final int COL_TRACE_ID = 64;
    static final int COL_GENERATOR_URL = 512;

    private final AlertRepository alertRepository;
    private final DiagnosisResultRepository diagnosisResultRepository;
    private final DiagnosisProperties diagnosisProperties;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;
    /** 逐条告警独立事务（REQUIRES_NEW），保证单条坏数据不毒化整批。 */
    private final TransactionTemplate itemTransaction;

    public AlertServiceImpl(AlertRepository alertRepository,
                            DiagnosisResultRepository diagnosisResultRepository,
                            DiagnosisProperties diagnosisProperties,
                            ObjectMapper objectMapper,
                            ApplicationEventPublisher eventPublisher,
                            PlatformTransactionManager transactionManager) {
        this.alertRepository = alertRepository;
        this.diagnosisResultRepository = diagnosisResultRepository;
        this.diagnosisProperties = diagnosisProperties;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
        this.itemTransaction = new TransactionTemplate(transactionManager);
        this.itemTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    private static Map<String, Integer> buildSeverityRank() {
        Map<String, Integer> map = new LinkedHashMap<String, Integer>();
        map.put(SEV_INFO, 1);
        map.put(SEV_WARN, 2);
        map.put(SEV_MINOR, 3);
        map.put(SEV_MAJOR, 4);
        map.put(SEV_CRITICAL, 5);
        return map;
    }

    // =================================================================
    // Webhook 接入
    // =================================================================

    @Override
    public WebhookIngestResult ingestWebhook(AlertmanagerWebhookPayload payload, String rawJson) {
        if (payload == null || payload.getAlerts() == null || payload.getAlerts().isEmpty()) {
            return new WebhookIngestResult(0);
        }
        List<AlertmanagerWebhookPayload.AlertItem> items = payload.getAlerts();
        WebhookIngestResult result = new WebhookIngestResult(items.size());

        // 逐条独立事务（REQUIRES_NEW）：一条坏数据（字段超长、JSON 非法、约束冲突）只回滚它自己，
        // 不会把共享事务标成 rollback-only 从而毒化整批 500。
        for (int i = 0; i < items.size(); i++) {
            AlertmanagerWebhookPayload.AlertItem item = items.get(i);
            try {
                itemTransaction.executeWithoutResult(status -> handleAlertItem(item, rawJson));
            } catch (RuntimeException ex) {
                boolean retryable = isTransient(ex);
                log.error("处理单条告警失败，已隔离: index={}, fingerprint={}, retryable={}, error={}",
                        i, item == null ? null : item.getFingerprint(), retryable, ex.getMessage(), ex);
                result.addFailure(new WebhookIngestResult.Failure(
                        i,
                        item == null ? null : item.getFingerprint(),
                        ex.getClass().getSimpleName() + ": " + ex.getMessage(),
                        retryable));
            }
        }
        if (result.getRejected() > 0) {
            log.warn("Webhook 批量处理部分失败: total={}, accepted={}, rejected={}",
                    result.getTotal(), result.getAccepted(), result.getRejected());
        }
        return result;
    }

    /**
     * 瞬时故障判定：数据库连接/超时/死锁等可重试；字段超长、约束冲突、JSON 非法属于永久性错误，
     * 重投也不会成功，必须避免让 Alertmanager 无限重试。
     */
    private static boolean isTransient(RuntimeException ex) {
        Throwable cursor = ex;
        while (cursor != null) {
            if (cursor instanceof org.springframework.dao.TransientDataAccessException
                    || cursor instanceof org.springframework.dao.RecoverableDataAccessException
                    || cursor instanceof java.sql.SQLTransientException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    @Override
    @Transactional
    public void handleAlertItem(AlertmanagerWebhookPayload.AlertItem item, String rawJson) {
        if (item == null) {
            return;
        }

        String fingerprint = resolveFingerprint(item);
        boolean isFiring = "firing".equalsIgnoreCase(item.getStatus());

        Alert alert = alertRepository.findByFingerprintForUpdate(fingerprint).orElse(null);
        boolean wasFiring;
        boolean transitionedToFiring;

        if (alert == null) {
            alert = createAlert(item, fingerprint, rawJson, isFiring);
            alert = alertRepository.save(alert);
            wasFiring = false;
            transitionedToFiring = isFiring;
            log.info("新建告警: id={}, fingerprint={}, severity={}, status={}",
                    alert.getId(), alert.getFingerprint(), alert.getSeverity(), alert.getStatus());
        } else {
            wasFiring = "FIRING".equals(alert.getStatus()) || "ACKED".equals(alert.getStatus());
            updateAlert(alert, item, rawJson, isFiring);
            alert = alertRepository.saveAndFlush(alert);
            // 只有"从非活跃态进入 firing"才需要新建诊断任务：
            // 重复 firing（Alertmanager 周期性重发）不再重复消耗模型 Token
            transitionedToFiring = isFiring && !wasFiring;
            log.info("更新告警: id={}, fingerprint={}, status={}, transitionedToFiring={}",
                    alert.getId(), alert.getFingerprint(), alert.getStatus(), transitionedToFiring);
        }

        if (transitionedToFiring) {
            // 关键：诊断任务在本业务事务内原子落库（ON DUPLICATE KEY UPDATE + 唯一约束保证同一告警仅一个活跃任务）。
            // Alert 与 DiagnosisResult 同时提交或同时回滚；事件仅用于唤醒。
            // 说明：MySQL Connector/J 默认 useAffectedRows=false（CLIENT_FOUND_ROWS），
            // ON DUPLICATE KEY UPDATE 的“重复无变更”同样可能返回 1，因此不能依据影响行数判断新建还是复用。
            // 这里只表达“任务已就绪”；真实数据库错误仍会抛出异常，不会被误判为“已存在”。
            diagnosisResultRepository.insertPendingIfAbsent(
                    alert.getId(), null, "AUTO", diagnosisProperties.getMaxAttempts());
            log.info("自动诊断任务已就绪（新建或复用已有活跃任务）: alertId={}", alert.getId());
            eventPublisher.publishEvent(new AlertFiringEvent(alert.getId()));
        } else if (!isFiring) {
            // 恢复事件：无论新建还是重复通知都发布，但下游 onAlertResolved 对终态 Incident
            // 直接返回（幂等），因此重复投递不会覆盖人工 resolvedBy，也不会重复关闭。
            eventPublisher.publishEvent(new AlertResolvedEvent(alert.getId()));
        }
    }

    // =================================================================
    // 幂等键解析
    // =================================================================

    private String resolveFingerprint(AlertmanagerWebhookPayload.AlertItem item) {
        if (StringUtils.hasText(item.getFingerprint())) {
            // fingerprint 是幂等键，截断会造成"同一告警换 key"→重复插入/唯一键冲突，
            // 因此超长直接判定为非法数据（按永久性错误隔离到本条目），不做截断。
            if (item.getFingerprint().length() > COL_FINGERPRINT) {
                throw new IllegalArgumentException("fingerprint 超长: length="
                        + item.getFingerprint().length() + ", max=" + COL_FINGERPRINT);
            }
            return item.getFingerprint();
        }
        Map<String, String> labels = item.getLabels() == null ? new LinkedHashMap<String, String>() : item.getLabels();
        Map<String, String> annotations = item.getAnnotations() == null ? new LinkedHashMap<String, String>() : item.getAnnotations();
        String name = firstNonBlank(labels.get("alertname"), annotations.get("summary"), "Unnamed");
        StringBuilder sb = new StringBuilder();
        sb.append(labels.toString()).append('|').append(name);
        return HashUtils.sha256(sb.toString());
    }

    // =================================================================
    // 新建 / 更新
    // =================================================================

    private Alert createAlert(AlertmanagerWebhookPayload.AlertItem item,
                              String fingerprint, String rawJson, boolean isFiring) {
        Alert a = new Alert();
        a.setFingerprint(fit(fingerprint, COL_FINGERPRINT));
        a.setSource("ALERTMANAGER");
        a.setCreatorId(null);

        Map<String, String> labels = nvlMap(item.getLabels());
        Map<String, String> annotations = nvlMap(item.getAnnotations());

        a.setName(fit(firstNonBlank(
                labels.get("alertname"),
                annotations.get("summary"),
                "Unnamed Alert"), COL_NAME));
        a.setSeverity(fit(normalizeSeverity(labels.get("severity")), COL_SEVERITY));
        a.setService(fit(firstNonBlank(
                labels.get("service"),
                labels.get("job"),
                labels.get("namespace")), COL_SERVICE));
        a.setTarget(fit(firstNonBlank(
                labels.get("instance"),
                labels.get("host"),
                labels.get("pod")), COL_TARGET));
        a.setMessage(fit(firstNonBlank(annotations.get("description"), annotations.get("summary")), COL_MESSAGE));

        a.setRuleId(fit(labels.get("alertname"), COL_RULE_ID));
        a.setTraceId(fit(labels.get("trace_id"), COL_TRACE_ID));
        a.setGeneratorUrl(fit(item.getGeneratorURL(), COL_GENERATOR_URL));

        try {
            a.setLabelsJson(objectMapper.writeValueAsString(labels));
        } catch (JsonProcessingException ex) {
            log.warn("labels 序列化失败: {}", ex.getMessage());
            a.setLabelsJson("{}");
        }
        try {
            a.setAnnotationsJson(objectMapper.writeValueAsString(annotations));
        } catch (JsonProcessingException ex) {
            log.warn("annotations 序列化失败: {}", ex.getMessage());
            a.setAnnotationsJson("{}");
        }
        a.setRawDataJson(rawJson);

        LocalDateTime now = LocalDateTime.now();
        LocalDateTime startsAt = parseRfc3339(item.getStartsAt());
        LocalDateTime endsAt = parseRfc3339(item.getEndsAt());

        if (isFiring) {
            a.setStatus("FIRING");
            a.setStartedAt(startsAt != null ? startsAt : now);
            a.setFiredAt(now);
            a.setRecoveredAt(null);
        } else {
            a.setStatus("RESOLVED");
            a.setStartedAt(startsAt != null ? startsAt : now);
            a.setFiredAt(startsAt != null ? startsAt : now);
            a.setRecoveredAt(endsAt != null ? endsAt : now);
        }
        return a;
    }

    /**
     * 更新已有记录（状态机：RESOLVED/新建 → FIRING → ACKED → RESOLVED）。
     *
     * <p>只负责状态与字段刷新；是否需要发事件由 {@link #handleAlertItem} 依据
     * "是否发生 firing 跃迁"判断，避免重复 firing 反复触发诊断。
     */
    private void updateAlert(Alert alert, AlertmanagerWebhookPayload.AlertItem item,
                             String rawJson, boolean isFiring) {
        boolean wasFiring = "FIRING".equals(alert.getStatus()) || "ACKED".equals(alert.getStatus());
        LocalDateTime now = LocalDateTime.now();
        LocalDateTime startsAt = parseRfc3339(item.getStartsAt());
        LocalDateTime endsAt = parseRfc3339(item.getEndsAt());

        if (isFiring) {
            if (!wasFiring) {
                // resolved → firing：重新触发
                alert.setStatus("FIRING");
                alert.setRecoveredAt(null);
                alert.setStartedAt(startsAt != null ? startsAt : now);
            } else {
                // firing → firing：保持 FIRING / ACKED，只更新 firedAt
                if (!"ACKED".equals(alert.getStatus())) {
                    alert.setStatus("FIRING");
                }
            }
            alert.setFiredAt(now);
            // severity 升级
            String incoming = normalizeSeverity(firstNonBlank(nvlMap(item.getLabels()).get("severity"), alert.getSeverity()));
            if (isSeverityWorse(incoming, alert.getSeverity())) {
                alert.setSeverity(incoming);
            }
        } else {
            // firing/acked → resolved
            alert.setStatus("RESOLVED");
            alert.setRecoveredAt(endsAt != null ? endsAt : now);
        }

        // 无论如何，刷新 generatorUrl / labelsJson / annotationsJson / rawDataJson
        alert.setGeneratorUrl(fit(item.getGeneratorURL(), COL_GENERATOR_URL));
        try {
            alert.setLabelsJson(objectMapper.writeValueAsString(nvlMap(item.getLabels())));
        } catch (JsonProcessingException ex) {
            log.warn("labels 序列化失败: {}", ex.getMessage());
        }
        try {
            alert.setAnnotationsJson(objectMapper.writeValueAsString(nvlMap(item.getAnnotations())));
        } catch (JsonProcessingException ex) {
            log.warn("annotations 序列化失败: {}", ex.getMessage());
        }
        alert.setRawDataJson(rawJson);
        // 更新路径同样按列宽截断，避免"新告警能入库、同名告警后续推送超长"这种不对称失败
        alert.setSeverity(fit(normalizeSeverity(alert.getSeverity()), COL_SEVERITY));
        alert.setService(fit(alert.getService(), COL_SERVICE));
        alert.setTarget(fit(alert.getTarget(), COL_TARGET));
        alert.setMessage(fit(alert.getMessage(), COL_MESSAGE));
        alert.setName(fit(alert.getName(), COL_NAME));
        alert.setRuleId(fit(alert.getRuleId(), COL_RULE_ID));
        alert.setTraceId(fit(alert.getTraceId(), COL_TRACE_ID));
    }

    private boolean isSeverityWorse(String candidate, String current) {
        Integer ci = SEVERITY_RANK.get(candidate == null ? "" : candidate.toUpperCase());
        Integer cj = SEVERITY_RANK.get(current == null ? "" : current.toUpperCase());
        if (ci == null || cj == null) {
            return false;
        }
        return ci.intValue() > cj.intValue();
    }

    // =================================================================
    // 查询 + 归属校验
    // =================================================================

    @Override
    @Transactional(readOnly = true)
    public Page<AlertResponse> list(Long creatorId, String severity, String status,
                                    String service, Pageable pageable) {
        // 可见范围：creatorId IS NULL（系统告警） OR creatorId = 当前用户
        // 过滤参数与入库 severity 使用同一套大写规范值，避免前端传 CRITICAL 查不到库里的 critical
        String normalizedSeverity = StringUtils.hasText(severity) ? normalizeSeverity(severity) : null;
        Page<Alert> page = alertRepository.findVisibleByFilters(
                creatorId, normalizedSeverity, status, service, nullSafePageable(pageable));
        return page.map(AlertResponse::from);
    }

    private Pageable nullSafePageable(Pageable p) {
        return p == null ? Pageable.ofSize(20).first() : p;
    }

    @Override
    @Transactional(readOnly = true)
    public AlertResponse getDetail(Long id, Long creatorId) {
        Alert alert = alertRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("告警不存在或无权限访问"));
        checkAccess(alert, creatorId);
        return AlertResponse.from(alert);
    }

    @Override
    @Transactional(readOnly = true)
    public void assertAccessible(Long alertId, Long creatorId) {
        Alert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> new NotFoundException("告警不存在或无权限访问"));
        checkAccess(alert, creatorId);
    }

    private void checkAccess(Alert alert, Long creatorId) {
        if (alert.getCreatorId() == null) {
            // 系统告警对所有人可见
            return;
        }
        if (creatorId == null || !creatorId.equals(alert.getCreatorId())) {
            throw new NotFoundException("告警不存在或无权限访问");
        }
    }

    // =================================================================
    // ACK / Resolve
    // =================================================================

    @Override
    @Transactional
    public AlertResponse acknowledge(Long id, Long userId) {
        Alert alert = alertRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("告警不存在或无权限访问"));
        checkAccess(alert, userId);
        String status = alert.getStatus();
        if ("RESOLVED".equals(status)) {
            throw new ConflictException("已恢复的告警不能 ACK");
        }
        if ("CLOSED".equals(status)) {
            throw new ConflictException("已关闭的告警不能 ACK");
        }
        if ("ACKED".equals(status)) {
            // 幂等：重复 ACK 不报错，也不覆盖首次确认人与时间
            return AlertResponse.from(alert);
        }
        LocalDateTime now = LocalDateTime.now();
        // 条件 UPDATE：WHERE status = 'FIRING'，与 webhook 的并发状态变更互斥，杜绝丢失更新
        int updated = alertRepository.acknowledgeIfFiring(id, userId, now);
        if (updated == 0) {
            throw new ConflictException("告警状态已被并发修改，请刷新后重试");
        }
        Alert reloaded = alertRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("告警不存在或无权限访问"));
        return AlertResponse.from(reloaded);
    }

    @Override
    @Transactional
    public AlertResponse resolve(Long id, Long userId) {
        Alert alert = alertRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("告警不存在或无权限访问"));
        checkAccess(alert, userId);
        String status = alert.getStatus();
        if ("RESOLVED".equals(status)) {
            return AlertResponse.from(alert);
        }
        if ("CLOSED".equals(status)) {
            throw new ConflictException("已关闭的告警不能手动恢复");
        }
        LocalDateTime now = LocalDateTime.now();
        int updated = alertRepository.resolveIfActive(id, userId, now);
        if (updated == 0) {
            throw new ConflictException("告警状态已被并发修改，请刷新后重试");
        }
        Alert saved = alertRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("告警不存在或无权限访问"));
        eventPublisher.publishEvent(new AlertResolvedEvent(saved.getId()));
        return AlertResponse.from(saved);
    }

    // =================================================================
    // Stats
    // =================================================================

    @Override
    @Transactional(readOnly = true)
    public AlertStatsResponse stats(Long creatorId) {
        AlertStatsResponse r = new AlertStatsResponse();

        long total;
        long firing;
        long acked;
        long resolved;

        if (creatorId == null) {
            total = alertRepository.count();
            firing = alertRepository.countByStatus("FIRING");
            acked = alertRepository.countByStatus("ACKED");
            resolved = alertRepository.countByStatus("RESOLVED");
        } else {
            // 可见范围：creatorId is null OR creatorId = 自己
            total = alertRepository.countVisibleByStatus(creatorId, "FIRING")
                    + alertRepository.countVisibleByStatus(creatorId, "ACKED")
                    + alertRepository.countVisibleByStatus(creatorId, "RESOLVED")
                    + alertRepository.countVisibleByStatus(creatorId, "CLOSED");
            firing = alertRepository.countVisibleByStatus(creatorId, "FIRING");
            acked = alertRepository.countVisibleByStatus(creatorId, "ACKED");
            resolved = alertRepository.countVisibleByStatus(creatorId, "RESOLVED");
        }

        r.setTotal(total);
        r.setFiringCount(firing);
        r.setAckedCount(acked);
        r.setResolvedCount(resolved);

        List<Object[]> sevRows = creatorId == null
                ? alertRepository.countSeverityGroup()
                : alertRepository.countSeverityGroupVisible(creatorId);
        Map<String, Long> severityMap = new LinkedHashMap<String, Long>();
        severityMap.put(SEV_CRITICAL, 0L);
        severityMap.put(SEV_MAJOR, 0L);
        severityMap.put(SEV_MINOR, 0L);
        severityMap.put(SEV_WARN, 0L);
        severityMap.put(SEV_INFO, 0L);
        for (Object[] row : sevRows) {
            // 历史数据里存在未规范化的 severity（如 alertmanager 原始值 "critical"），
            // 直接按原值 put 会让同一级别出现 CRITICAL/critical 两个键（2026-12-24 实测），
            // 归一化后再合并计数，保证同一规范值只有一个键。
            String level = normalizeSeverity((String) row[0]);
            Long prev = severityMap.get(level);
            severityMap.put(level, (prev == null ? 0L : prev) + (Long) row[1]);
        }
        r.setSeverityCounts(severityMap);

        Map<String, Long> statusMap = new LinkedHashMap<String, Long>();
        statusMap.put("FIRING", firing);
        statusMap.put("ACKED", acked);
        statusMap.put("RESOLVED", resolved);
        r.setStatusCounts(statusMap);

        return r;
    }

    // =================================================================
    // 工具方法
    // =================================================================

    private static LocalDateTime parseRfc3339(String value) {
        if (!StringUtils.hasText(value)) {
            return null;
        }
        try {
            // Alertmanager 给的是 RFC3339，可能带 "Z" 后缀
            return Instant.parse(value).atZone(ZoneId.systemDefault()).toLocalDateTime();
        } catch (DateTimeParseException ex) {
            try {
                // 也可能是无时区的 ISO_LOCAL_DATE_TIME
                return LocalDateTime.parse(value, DateTimeFormatter.ISO_LOCAL_DATE_TIME);
            } catch (DateTimeParseException ex2) {
                log.warn("无法解析时间字符串: {}", value);
                return null;
            }
        }
    }

    private static Map<String, String> nvlMap(Map<String, String> in) {
        return in == null ? new LinkedHashMap<String, String>() : in;
    }

    /**
     * 统一 severity 规范值：去空白并转大写；Alertmanager 常见的 warning 归并为 WARN，空值默认 WARN。
     * 入库、过滤条件和严重度升级比较都走这里，避免库里同时存在 critical / CRITICAL 两种写法。
     */
    private static String normalizeSeverity(String raw) {
        if (raw == null) {
            return SEV_WARN;
        }
        String normalized = raw.trim().toUpperCase(Locale.ROOT);
        if (normalized.isEmpty()) {
            return SEV_WARN;
        }
        if ("WARNING".equals(normalized)) {
            return SEV_WARN;
        }
        return normalized;
    }

    private static String firstNonBlank(String... candidates) {
        if (candidates == null) {
            return null;
        }
        for (String s : candidates) {
            if (StringUtils.hasText(s)) {
                return s.trim();
            }
        }
        return null;
    }

    /**
     * 按数据库列宽截断。
     *
     * <p>Alertmanager 的 annotations / generatorURL 长度完全不受控，而 MySQL 严格模式下
     * 超长写入会抛 DataIntegrityViolationException。不截断就意味着"一条超长 description
     * 可以让整批告警入库失败"，因此写入前统一按实体列宽裁剪，并记录原始长度便于追踪。
     */
    static String fit(String value, int maxLength) {
        if (value == null || value.length() <= maxLength) {
            return value;
        }
        log.warn("字段超长已截断: originalLength={}, maxLength={}, prefix={}",
                value.length(), maxLength, value.substring(0, Math.min(32, maxLength)));
        return value.substring(0, maxLength);
    }
}
