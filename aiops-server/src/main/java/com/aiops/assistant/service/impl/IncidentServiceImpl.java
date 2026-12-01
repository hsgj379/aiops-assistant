package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.NotFoundException;
import com.aiops.assistant.config.WebhookProperties;
import com.aiops.assistant.dto.IncidentDetailResponse;
import com.aiops.assistant.dto.IncidentResponse;
import com.aiops.assistant.entity.Alert;
import com.aiops.assistant.entity.AlertIncident;
import com.aiops.assistant.entity.Incident;
import com.aiops.assistant.event.AlertFiringEvent;
import com.aiops.assistant.event.AlertResolvedEvent;
import com.aiops.assistant.repository.AlertIncidentRepository;
import com.aiops.assistant.repository.AlertRepository;
import com.aiops.assistant.repository.IncidentRepository;
import com.aiops.assistant.service.IncidentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Incident 聚合实现。
 *
 * 设计要点：
 * - 一个 Alert 在同一时刻最多关联一个活动 Incident（AlertIncident 表 alert_id 唯一约束保证）。
 * - 匹配窗口：按相同 service + lastFiredAt >= now - windowMinutes 找活动的 OPEN / INVESTIGATING 事件。
 * - 关联规则：新告警进来先查 AlertIncident，避免重复关联；然后再决定是加入已有 Incident 还是新建。
 * - 自动关闭：当 Incident 下 FIRING / ACKED 告警数归零时自动置 RESOLVED。
 */
@Service
public class IncidentServiceImpl implements IncidentService {

    private static final Logger log = LoggerFactory.getLogger(IncidentServiceImpl.class);

    private static final List<String> ACTIVE_INCIDENT_STATUSES = Arrays.asList("OPEN", "INVESTIGATING");
    private static final List<String> ACTIVE_ALERT_STATUSES = Arrays.asList("FIRING", "ACKED");

    /** severity 越严重 rank 值越大 */
    private static final Map<String, Integer> SEVERITY_RANK = buildSeverityRank();

    private static Map<String, Integer> buildSeverityRank() {
        Map<String, Integer> map = new LinkedHashMap<String, Integer>();
        map.put("INFO", 1);
        map.put("WARN", 2);
        map.put("MINOR", 3);
        map.put("MAJOR", 4);
        map.put("CRITICAL", 5);
        return map;
    }

    private final IncidentRepository incidentRepository;
    private final AlertRepository alertRepository;
    private final AlertIncidentRepository alertIncidentRepository;
    private final WebhookProperties webhookProperties;

    public IncidentServiceImpl(IncidentRepository incidentRepository,
                               AlertRepository alertRepository,
                               AlertIncidentRepository alertIncidentRepository,
                               WebhookProperties webhookProperties) {
        this.incidentRepository = incidentRepository;
        this.alertRepository = alertRepository;
        this.alertIncidentRepository = alertIncidentRepository;
        this.webhookProperties = webhookProperties;
    }

    // =================================================================
    // 公共 API —— 可由 Controller 或 EventListener 调用
    // =================================================================

    @Override
    @Transactional
    public void onAlertFiring(Long alertId) {
        Alert alert = alertRepository.findById(alertId)
                .orElseThrow(() -> new NotFoundException("告警不存在"));

        // 1. 不能重复关联
        if (alertIncidentRepository.findByAlertId(alert.getId()).isPresent()) {
            log.debug("告警 {} 已有关联 Incident，跳过聚合", alertId);
            return;
        }

        // 2. 没有 service 的告警无法聚合 —— 直接新建 Incident
        String service = alert.getService();
        if (!StringUtils.hasText(service)) {
            createAndBindIncident(alert);
            return;
        }

        // 3. 找匹配的活动 Incident（系统告警 creatorId=null 可见所有；如果是用户私有告警 creatorId!=null 则只匹配自己的 Incident）
        LocalDateTime windowStart = LocalDateTime.now()
                .minusMinutes((long) webhookProperties.getCorrelationWindowMinutes());
        Long creatorId = alert.getCreatorId();
        List<Incident> candidates = incidentRepository.findOpenByServiceAndWindow(
                creatorId == null ? 0L : creatorId,  // creatorId=null 时传 0 是为了让 OR 条件生效
                ACTIVE_INCIDENT_STATUSES, service, windowStart);

        if (!candidates.isEmpty()) {
            // 取最新的一个（已按 lastFiredAt DESC 排序）
            Incident target = candidates.get(0);
            bindAlertToIncident(alert, target);
            updateIncidentFromAlert(target, alert);
            incidentRepository.save(target);
            log.info("告警 {} 关联到已有 Incident {}（service={}）", alertId, target.getId(), service);
        } else {
            createAndBindIncident(alert);
        }
    }

    @Override
    @Transactional
    public void onAlertResolved(Long alertId) {
        Alert alert = alertRepository.findById(alertId).orElse(null);
        if (alert == null) {
            return;
        }
        Long incidentId = alertIncidentRepository.findIncidentIdByAlertId(alert.getId()).orElse(null);
        if (incidentId == null) {
            return;
        }
        Incident incident = incidentRepository.findById(incidentId).orElse(null);
        if (incident == null) {
            return;
        }

        // 查 Incident 下剩余多少 FIRING / ACKED 告警
        List<Long> alertIds = alertIncidentRepository.findAlertIdsByIncidentId(incident.getId());
        long remainingActive = alertIds.isEmpty() ? 0 :
                alertRepository.countByIdInAndStatusIn(alertIds, ACTIVE_ALERT_STATUSES);

        if (remainingActive == 0) {
            incident.setStatus("RESOLVED");
            incident.setResolvedBy(1L); // 系统自动关闭
            incident.setResolvedAt(LocalDateTime.now());
            incidentRepository.save(incident);
            log.info("Incident {} 自动关闭（所有关联告警已恢复）", incident.getId());
        } else {
            // 更新 alertCount 和 lastFiredAt
            incident.setAlertCount((int) alertIncidentRepository.countByIncidentId(incident.getId()));
            incidentRepository.save(incident);
        }
    }

    @Override
    @Transactional(readOnly = true)
    public Page<IncidentResponse> list(Long creatorId, String status, Pageable pageable) {
        Pageable safe = pageable == null ? Pageable.ofSize(20).first() : pageable;
        Page<Incident> page;
        if (StringUtils.hasText(status)) {
            page = incidentRepository.findVisibleByCreatorIdAndStatusOrderByLastFiredAtDesc(
                    creatorId, status, safe);
        } else {
            page = incidentRepository.findVisibleByCreatorIdOrderByLastFiredAtDesc(creatorId, safe);
        }
        return page.map(IncidentResponse::from);
    }

    @Override
    @Transactional(readOnly = true)
    public IncidentDetailResponse getDetail(Long id, Long creatorId) {
        Incident incident = incidentRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("事件不存在或无权限访问"));
        checkAccess(incident, creatorId);
        IncidentDetailResponse r = new IncidentDetailResponse();
        copyIncidentFields(incident, r);
        r.setAlertIds(alertIncidentRepository.findAlertIdsByIncidentId(incident.getId()));
        return r;
    }

    @Override
    @Transactional
    public IncidentResponse acknowledge(Long id, Long userId) {
        Incident incident = incidentRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("事件不存在或无权限访问"));
        checkAccess(incident, userId);
        if ("RESOLVED".equals(incident.getStatus()) || "CLOSED".equals(incident.getStatus())) {
            throw new IllegalArgumentException("已关闭的事件不能 ACK");
        }
        incident.setStatus("INVESTIGATING");
        incident.setAcknowledgedBy(userId);
        incident.setAcknowledgedAt(LocalDateTime.now());
        return IncidentResponse.from(incidentRepository.save(incident));
    }

    @Override
    @Transactional
    public IncidentResponse resolve(Long id, Long userId) {
        Incident incident = incidentRepository.findById(id)
                .orElseThrow(() -> new NotFoundException("事件不存在或无权限访问"));
        checkAccess(incident, userId);
        if ("RESOLVED".equals(incident.getStatus())) {
            return IncidentResponse.from(incident);
        }
        incident.setStatus("RESOLVED");
        incident.setResolvedBy(userId);
        incident.setResolvedAt(LocalDateTime.now());
        return IncidentResponse.from(incidentRepository.save(incident));
    }

    // =================================================================
    // 事件监听
    // =================================================================

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Async("incidentExecutor")
    public void onAlertFiringEvent(AlertFiringEvent event) {
        try {
            onAlertFiring(event.getAlertId());
        } catch (Exception ex) {
            log.error("Incident 聚合失败: alertId={}, error={}", event.getAlertId(), ex.getMessage(), ex);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Async("incidentExecutor")
    public void onAlertResolvedEvent(AlertResolvedEvent event) {
        try {
            onAlertResolved(event.getAlertId());
        } catch (Exception ex) {
            log.error("Incident 自动关闭检查失败: alertId={}, error={}", event.getAlertId(), ex.getMessage(), ex);
        }
    }

    // =================================================================
    // 内部工具
    // =================================================================

    private void createAndBindIncident(Alert alert) {
        Incident incident = new Incident();
        incident.setTitle(truncate(alert.getName(), 100));
        incident.setDescription(alert.getMessage());
        incident.setService(alert.getService());
        incident.setSeverity(firstNonBlank(alert.getSeverity(), "MINOR"));
        incident.setStatus("OPEN");
        incident.setCreatorId(alert.getCreatorId());
        incident.setAlertCount(1);
        incident.setFirstFiredAt(firstNonNull(alert.getStartedAt(), alert.getFiredAt(), LocalDateTime.now()));
        incident.setLastFiredAt(firstNonNull(alert.getFiredAt(), alert.getStartedAt(), LocalDateTime.now()));
        incident = incidentRepository.save(incident);

        AlertIncident ai = new AlertIncident();
        ai.setAlertId(alert.getId());
        ai.setIncidentId(incident.getId());
        alertIncidentRepository.save(ai);
        log.info("新建 Incident {}（service={}），绑定告警 {}", incident.getId(), incident.getService(), alert.getId());
    }

    private void bindAlertToIncident(Alert alert, Incident incident) {
        AlertIncident ai = new AlertIncident();
        ai.setAlertId(alert.getId());
        ai.setIncidentId(incident.getId());
        alertIncidentRepository.save(ai);
    }

    private void updateIncidentFromAlert(Incident incident, Alert alert) {
        incident.setAlertCount((int) alertIncidentRepository.countByIncidentId(incident.getId()));
        LocalDateTime firedAt = alert.getFiredAt();
        if (firedAt != null && (incident.getLastFiredAt() == null || firedAt.isAfter(incident.getLastFiredAt()))) {
            incident.setLastFiredAt(firedAt);
        }
        // severity 升级
        if (isSeverityWorse(alert.getSeverity(), incident.getSeverity())) {
            incident.setSeverity(alert.getSeverity());
        }
    }

    private boolean isSeverityWorse(String candidate, String current) {
        Integer ci = SEVERITY_RANK.get(candidate == null ? "" : candidate.toUpperCase());
        Integer cj = SEVERITY_RANK.get(current == null ? "" : current.toUpperCase());
        if (ci == null || cj == null) {
            return false;
        }
        return ci.intValue() > cj.intValue();
    }

    private void checkAccess(Incident incident, Long creatorId) {
        if (incident.getCreatorId() == null) {
            return;
        }
        if (creatorId == null || !creatorId.equals(incident.getCreatorId())) {
            throw new NotFoundException("事件不存在或无权限访问");
        }
    }

    private void copyIncidentFields(Incident src, IncidentDetailResponse dst) {
        dst.setId(src.getId());
        dst.setTitle(src.getTitle());
        dst.setDescription(src.getDescription());
        dst.setSeverity(src.getSeverity());
        dst.setStatus(src.getStatus());
        dst.setService(src.getService());
        dst.setCreatorId(src.getCreatorId());
        dst.setAcknowledgedBy(src.getAcknowledgedBy());
        dst.setAcknowledgedAt(src.getAcknowledgedAt());
        dst.setResolvedBy(src.getResolvedBy());
        dst.setResolvedAt(src.getResolvedAt());
        dst.setFirstFiredAt(src.getFirstFiredAt());
        dst.setLastFiredAt(src.getLastFiredAt());
        dst.setAlertCount(src.getAlertCount());
        dst.setCreatedAt(src.getCreatedAt());
        dst.setUpdatedAt(src.getUpdatedAt());
    }

    private static String truncate(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max);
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

    private static LocalDateTime firstNonNull(LocalDateTime... candidates) {
        if (candidates == null) {
            return null;
        }
        for (LocalDateTime t : candidates) {
            if (t != null) {
                return t;
            }
        }
        return null;
    }
}
