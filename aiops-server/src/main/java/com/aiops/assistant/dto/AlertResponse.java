package com.aiops.assistant.dto;

import com.aiops.assistant.entity.Alert;

import java.time.LocalDateTime;

/**
 * 告警前端投影。JSON 列保留为 String 由前端自行 parse。
 */
public class AlertResponse {

    private Long id;
    private String ruleId;
    private String fingerprint;
    private String name;
    private String severity;
    private String status;
    private String source;
    private String service;
    private String target;
    private String message;
    private String traceId;
    private String labelsJson;
    private String annotationsJson;
    private String rawDataJson;
    private String generatorUrl;
    private Long creatorId;
    private Long acknowledgedBy;
    private LocalDateTime acknowledgedAt;
    private Long resolvedBy;
    private LocalDateTime startedAt;
    private LocalDateTime firedAt;
    private LocalDateTime recoveredAt;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static AlertResponse from(Alert a) {
        AlertResponse r = new AlertResponse();
        r.id = a.getId();
        r.ruleId = a.getRuleId();
        r.fingerprint = a.getFingerprint();
        r.name = a.getName();
        r.severity = a.getSeverity();
        r.status = a.getStatus();
        r.source = a.getSource();
        r.service = a.getService();
        r.target = a.getTarget();
        r.message = a.getMessage();
        r.traceId = a.getTraceId();
        r.labelsJson = a.getLabelsJson();
        r.annotationsJson = a.getAnnotationsJson();
        r.rawDataJson = a.getRawDataJson();
        r.generatorUrl = a.getGeneratorUrl();
        r.creatorId = a.getCreatorId();
        r.acknowledgedBy = a.getAcknowledgedBy();
        r.acknowledgedAt = a.getAcknowledgedAt();
        r.resolvedBy = a.getResolvedBy();
        r.startedAt = a.getStartedAt();
        r.firedAt = a.getFiredAt();
        r.recoveredAt = a.getRecoveredAt();
        r.createdAt = a.getCreatedAt();
        r.updatedAt = a.getUpdatedAt();
        return r;
    }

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
