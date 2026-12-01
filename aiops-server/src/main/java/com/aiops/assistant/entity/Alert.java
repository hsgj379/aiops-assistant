package com.aiops.assistant.entity;

import javax.persistence.Column;
import javax.persistence.Entity;
import javax.persistence.GeneratedValue;
import javax.persistence.GenerationType;
import javax.persistence.Id;
import javax.persistence.Table;
import java.time.LocalDateTime;

/**
 * 告警实体 —— 对应 alerts 表。
 * 设计要点：
 * - fingerprint：Alertmanager 的 32 位 hex 指纹，同一 firing 实例多次推送共享同一 fingerprint。
 *   用普通索引而非 UNIQUE，因为同一 fingerprint 会经历 FIRING → RESOLVED → FIRING 多次更新。
 * - creator_id：NULL 表示系统 webhook 接入；非 NULL 表示用户手动创建，JWT 鉴权隔离。
 * - labels_json / annotations_json / raw_data_json：保留原始 JSON 供前端按 key 查询，不拆成独立列。
 * - ack/resolve 双轨：自动（Alertmanager resolved）和手动（acknowledged_by/resolved_by）都记录。
 */
@Entity
@Table(name = "alerts")
public class Alert {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id")
    private Long id;

    /** Alertmanager 规则 ID 或 Prometheus group name */
    @Column(name = "rule_id", length = 64)
    private String ruleId;

    /** Alertmanager fingerprint —— 幂等键 */
    @Column(name = "fingerprint", length = 64, nullable = false)
    private String fingerprint = "";

    /** 告警名称（summary） */
    @Column(name = "name", nullable = false, length = 256)
    private String name;

    /** 告警级别：CRITICAL / MAJOR / MINOR / WARN / INFO */
    @Column(name = "severity", nullable = false, length = 16)
    private String severity = "WARN";

    /** 告警状态：FIRING / ACKED / RESOLVED / CLOSED */
    @Column(name = "status", nullable = false, length = 16)
    private String status = "FIRING";

    /** 来源：ALERTMANAGER / MANUAL */
    @Column(name = "source", length = 64)
    private String source;

    /** 所属服务（从 labels.service 提取或手动填入） */
    @Column(name = "service", length = 128)
    private String service;

    /** target：host / instance / pod 等目标标识 */
    @Column(name = "target", length = 256)
    private String target;

    /** 告警消息（description） */
    @Column(name = "message", length = 1024)
    private String message;

    @Column(name = "trace_id", length = 64)
    private String traceId;

    /** Prometheus labels JSON */
    @Column(name = "labels_json", columnDefinition = "JSON")
    private String labelsJson;

    /** Alertmanager annotations JSON */
    @Column(name = "annotations_json", columnDefinition = "JSON")
    private String annotationsJson;

    /** 原始 Alertmanager 事件 JSON */
    @Column(name = "raw_data_json", columnDefinition = "JSON")
    private String rawDataJson;

    /** Alertmanager generatorURL */
    @Column(name = "generator_url", length = 512)
    private String generatorUrl;

    /** 归属用户 ID —— NULL 表示 webhook 接入的系统告警 */
    @Column(name = "creator_id")
    private Long creatorId;

    @Column(name = "acknowledged_by")
    private Long acknowledgedBy;

    @Column(name = "acknowledged_at")
    private LocalDateTime acknowledgedAt;

    @Column(name = "resolved_by")
    private Long resolvedBy;

    /** 首次触发时间（Alertmanager startsAt） */
    @Column(name = "started_at")
    private LocalDateTime startedAt;

    /** 最近一次触发时间（Alertmanager firesAt） */
    @Column(name = "fired_at")
    private LocalDateTime firedAt;

    @Column(name = "recovered_at")
    private LocalDateTime recoveredAt;

    @Column(name = "created_at", insertable = false, updatable = false)
    private LocalDateTime createdAt;

    @Column(name = "updated_at", insertable = false, updatable = false)
    private LocalDateTime updatedAt;

    // ===== getters/setters =====

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getRuleId() { return ruleId; }
    public void setRuleId(String ruleId) { this.ruleId = ruleId; }
    public String getFingerprint() { return fingerprint; }
    public void setFingerprint(String fingerprint) { this.fingerprint = fingerprint; }
    public String getName() { return name; }
    public void setName(String name) { this.name = name; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getSource() { return source; }
    public void setSource(String source) { this.source = source; }
    public String getService() { return service; }
    public void setService(String service) { this.service = service; }
    public String getTarget() { return target; }
    public void setTarget(String target) { this.target = target; }
    public String getMessage() { return message; }
    public void setMessage(String message) { this.message = message; }
    public String getTraceId() { return traceId; }
    public void setTraceId(String traceId) { this.traceId = traceId; }
    public String getLabelsJson() { return labelsJson; }
    public void setLabelsJson(String labelsJson) { this.labelsJson = labelsJson; }
    public String getAnnotationsJson() { return annotationsJson; }
    public void setAnnotationsJson(String annotationsJson) { this.annotationsJson = annotationsJson; }
    public String getRawDataJson() { return rawDataJson; }
    public void setRawDataJson(String rawDataJson) { this.rawDataJson = rawDataJson; }
    public String getGeneratorUrl() { return generatorUrl; }
    public void setGeneratorUrl(String generatorUrl) { this.generatorUrl = generatorUrl; }
    public Long getCreatorId() { return creatorId; }
    public void setCreatorId(Long creatorId) { this.creatorId = creatorId; }
    public Long getAcknowledgedBy() { return acknowledgedBy; }
    public void setAcknowledgedBy(Long acknowledgedBy) { this.acknowledgedBy = acknowledgedBy; }
    public LocalDateTime getAcknowledgedAt() { return acknowledgedAt; }
    public void setAcknowledgedAt(LocalDateTime acknowledgedAt) { this.acknowledgedAt = acknowledgedAt; }
    public Long getResolvedBy() { return resolvedBy; }
    public void setResolvedBy(Long resolvedBy) { this.resolvedBy = resolvedBy; }
    public LocalDateTime getStartedAt() { return startedAt; }
    public void setStartedAt(LocalDateTime startedAt) { this.startedAt = startedAt; }
    public LocalDateTime getFiredAt() { return firedAt; }
    public void setFiredAt(LocalDateTime firedAt) { this.firedAt = firedAt; }
    public LocalDateTime getRecoveredAt() { return recoveredAt; }
    public void setRecoveredAt(LocalDateTime recoveredAt) { this.recoveredAt = recoveredAt; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
