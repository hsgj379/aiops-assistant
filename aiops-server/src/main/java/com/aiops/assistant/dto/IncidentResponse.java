package com.aiops.assistant.dto;

import com.aiops.assistant.entity.Incident;

import java.time.LocalDateTime;

/**
 * 事件前端投影。
 */
public class IncidentResponse {

    private Long id;
    private String title;
    private String description;
    private String severity;
    private String status;
    private String service;
    private Long creatorId;
    private Long acknowledgedBy;
    private LocalDateTime acknowledgedAt;
    private Long resolvedBy;
    private LocalDateTime resolvedAt;
    private LocalDateTime firstFiredAt;
    private LocalDateTime lastFiredAt;
    private Integer alertCount;
    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    public static IncidentResponse from(Incident i) {
        IncidentResponse r = new IncidentResponse();
        r.id = i.getId();
        r.title = i.getTitle();
        r.description = i.getDescription();
        r.severity = i.getSeverity();
        r.status = i.getStatus();
        r.service = i.getService();
        r.creatorId = i.getCreatorId();
        r.acknowledgedBy = i.getAcknowledgedBy();
        r.acknowledgedAt = i.getAcknowledgedAt();
        r.resolvedBy = i.getResolvedBy();
        r.resolvedAt = i.getResolvedAt();
        r.firstFiredAt = i.getFirstFiredAt();
        r.lastFiredAt = i.getLastFiredAt();
        r.alertCount = i.getAlertCount();
        r.createdAt = i.getCreatedAt();
        r.updatedAt = i.getUpdatedAt();
        return r;
    }

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getDescription() { return description; }
    public void setDescription(String description) { this.description = description; }
    public String getSeverity() { return severity; }
    public void setSeverity(String severity) { this.severity = severity; }
    public String getStatus() { return status; }
    public void setStatus(String status) { this.status = status; }
    public String getService() { return service; }
    public void setService(String service) { this.service = service; }
    public Long getCreatorId() { return creatorId; }
    public void setCreatorId(Long creatorId) { this.creatorId = creatorId; }
    public Long getAcknowledgedBy() { return acknowledgedBy; }
    public void setAcknowledgedBy(Long acknowledgedBy) { this.acknowledgedBy = acknowledgedBy; }
    public LocalDateTime getAcknowledgedAt() { return acknowledgedAt; }
    public void setAcknowledgedAt(LocalDateTime acknowledgedAt) { this.acknowledgedAt = acknowledgedAt; }
    public Long getResolvedBy() { return resolvedBy; }
    public void setResolvedBy(Long resolvedBy) { this.resolvedBy = resolvedBy; }
    public LocalDateTime getResolvedAt() { return resolvedAt; }
    public void setResolvedAt(LocalDateTime resolvedAt) { this.resolvedAt = resolvedAt; }
    public LocalDateTime getFirstFiredAt() { return firstFiredAt; }
    public void setFirstFiredAt(LocalDateTime firstFiredAt) { this.firstFiredAt = firstFiredAt; }
    public LocalDateTime getLastFiredAt() { return lastFiredAt; }
    public void setLastFiredAt(LocalDateTime lastFiredAt) { this.lastFiredAt = lastFiredAt; }
    public Integer getAlertCount() { return alertCount; }
    public void setAlertCount(Integer alertCount) { this.alertCount = alertCount; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public void setCreatedAt(LocalDateTime createdAt) { this.createdAt = createdAt; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
