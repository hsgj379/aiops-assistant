package com.aiops.assistant.dto;

import java.time.LocalDateTime;

/**
 * 工作台最近知识库轻量项：不含正文，仅展示列表与索引状态所需字段。
 */
public class DashboardRecentItem {

    private Long id;
    private String title;
    private String indexStatus;
    private Long activeRevision;
    private LocalDateTime updatedAt;

    public Long getId() { return id; }
    public void setId(Long id) { this.id = id; }
    public String getTitle() { return title; }
    public void setTitle(String title) { this.title = title; }
    public String getIndexStatus() { return indexStatus; }
    public void setIndexStatus(String indexStatus) { this.indexStatus = indexStatus; }
    public Long getActiveRevision() { return activeRevision; }
    public void setActiveRevision(Long activeRevision) { this.activeRevision = activeRevision; }
    public LocalDateTime getUpdatedAt() { return updatedAt; }
    public void setUpdatedAt(LocalDateTime updatedAt) { this.updatedAt = updatedAt; }
}
