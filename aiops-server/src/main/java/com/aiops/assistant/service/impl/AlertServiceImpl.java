package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.ConflictException;
import com.aiops.assistant.common.HashUtils;
import com.aiops.assistant.common.NotFoundException;
import com.aiops.assistant.config.DiagnosisProperties;
import com.aiops.assistant.dto.AlertResponse;
import com.aiops.assistant.dto.AlertStatsResponse;
import com.aiops.assistant.dto.AlertmanagerWebhookPayload;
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
import org.springframework.transaction.annotation.Transactional;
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

    private final AlertRepository alertRepository;
    private final DiagnosisResultRepository diagnosisResultRepository;
    private final DiagnosisProperties diagnosisProperties;
    private final ObjectMapper objectMapper;
    private final ApplicationEventPublisher eventPublisher;

    public AlertServiceImpl(AlertRepository alertRepository,
                            DiagnosisResultRepository diagnosisResultRepository,
                            DiagnosisProperties diagnosisProperties,
                            ObjectMapper objectMapper,
                            ApplicationEventPublisher eventPublisher) {
        this.alertRepository = alertRepository;
        this.diagnosisResultRepository = diagnosisResultRepository;
        this.diagnosisProperties = diagnosisProperties;
        this.objectMapper = objectMapper;
        this.eventPublisher = eventPublisher;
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
    @Transactional
    public void ingestWebhook(AlertmanagerWebhookPayload payload, String rawJson) {
        if (payload == null || payload.getAlerts() == null || payload.getAlerts().isEmpty()) {
            return;
        }
        for (AlertmanagerWebhookPayload.AlertItem item : payload.getAlerts()) {
            try {
                handleAlertItem(item, rawJson);
            } catch (Exception ex) {
                log.error("处理单条告警失败，跳过继续: fingerprint={}, error={}",
                        item.getFingerprint(), ex.getMessage(), ex);
            }
        }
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
        boolean firingAfterUpdate;

        if (alert == null) {
            alert = createAlert(item, fingerprint, rawJson, isFiring);
            alert = alertRepository.save(alert);
            firingAfterUpdate = isFiring;
            log.info("新建告警: id={}, fingerprint={}, severity={}, status={}",
                    alert.getId(), alert.getFingerprint(), alert.getSeverity(), alert.getStatus());
        } else {
            firingAfterUpdate = updateAlert(alert, item, rawJson, isFiring);
            alert = alertRepository.saveAndFlush(alert);
            log.info("更新告警: id={}, fingerprint={}, status={}",
                    alert.getId(), alert.getFingerprint(), alert.getStatus());
        }

        // 事务提交后触发异步事件
        if (firingAfterUpdate) {
            // 关键：诊断任务在本业务事务内原子落库（ON DUPLICATE KEY UPDATE + 唯一约束保证同一告警仅一个活跃任务）。
            // Alert 与 DiagnosisResult 同时提交或同时回滚；事件仅用于唤醒。
            // 说明：MySQL Connector/J 默认 useAffectedRows=false（CLIENT_FOUND_ROWS），
            // ON DUPLICATE KEY UPDATE 的“重复无变更”同样可能返回 1，因此不能依据影响行数判断新建还是复用。
            // 这里只表达“任务已就绪”；真实数据库错误仍会抛出异常，不会被误判为“已存在”。
            diagnosisResultRepository.insertPendingIfAbsent(
                    alert.getId(), null, "AUTO", diagnosisProperties.getMaxAttempts());
            log.info("自动诊断任务已就绪（新建或复用已有活跃任务）: alertId={}", alert.getId());
            eventPublisher.publishEvent(new AlertFiringEvent(alert.getId()));
        } else {
            eventPublisher.publishEvent(new AlertResolvedEvent(alert.getId()));
        }
    }

    // =================================================================
    // 幂等键解析
    // =================================================================

    private String resolveFingerprint(AlertmanagerWebhookPayload.AlertItem item) {
        if (StringUtils.hasText(item.getFingerprint())) {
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
        a.setFingerprint(fingerprint);
        a.setSource("ALERTMANAGER");
        a.setCreatorId(null);

        Map<String, String> labels = nvlMap(item.getLabels());
        Map<String, String> annotations = nvlMap(item.getAnnotations());

        a.setName(firstNonBlank(
                labels.get("alertname"),
                annotations.get("summary"),
                "Unnamed Alert"));
        a.setSeverity(normalizeSeverity(labels.get("severity")));
        a.setService(firstNonBlank(
                labels.get("service"),
                labels.get("job"),
                labels.get("namespace")));
        a.setTarget(firstNonBlank(
                labels.get("instance"),
                labels.get("host"),
                labels.get("pod")));
        a.setMessage(firstNonBlank(annotations.get("description"), annotations.get("summary")));

        a.setRuleId(labels.get("alertname"));
        a.setTraceId(labels.get("trace_id"));
        a.setGeneratorUrl(item.getGeneratorURL());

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
     * 更新已有记录。返回值表示本次更新后告警是否处于 FIRING 状态，供上层决定发布哪个事件。
     */
    private boolean updateAlert(Alert alert, AlertmanagerWebhookPayload.AlertItem item,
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
        alert.setGeneratorUrl(item.getGeneratorURL());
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
        return isFiring;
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
        if ("RESOLVED".equals(alert.getStatus())) {
            throw new ConflictException("已恢复的告警不能 ACK");
        }
        alert.setStatus("ACKED");
        alert.setAcknowledgedBy(userId);
        alert.setAcknowledgedAt(LocalDateTime.now());
        return AlertResponse.from(alertRepository.save(alert));
    }

    @Override
    @Transactional
    public AlertResponse resolve(Long id, Long userId) {
        Alert alert = alertRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("告警不存在或无权限访问"));
        checkAccess(alert, userId);
        if ("RESOLVED".equals(alert.getStatus())) {
            return AlertResponse.from(alert);
        }
        alert.setStatus("RESOLVED");
        alert.setResolvedBy(userId);
        alert.setRecoveredAt(LocalDateTime.now());
        Alert saved = alertRepository.saveAndFlush(alert);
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
            severityMap.put((String) row[0], (Long) row[1]);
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
}
