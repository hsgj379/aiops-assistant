package com.aiops.assistant.dto;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 告警聚合统计。severityCounts / statusCounts 用 LinkedHashMap 保持前端关心的顺序。
 */
public class AlertStatsResponse {

    private long total;
    private long firingCount;
    private long ackedCount;
    private long resolvedCount;
    private Map<String, Long> severityCounts = new LinkedHashMap<String, Long>();
    private Map<String, Long> statusCounts = new LinkedHashMap<String, Long>();

    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }
    public long getFiringCount() { return firingCount; }
    public void setFiringCount(long firingCount) { this.firingCount = firingCount; }
    public long getAckedCount() { return ackedCount; }
    public void setAckedCount(long ackedCount) { this.ackedCount = ackedCount; }
    public long getResolvedCount() { return resolvedCount; }
    public void setResolvedCount(long resolvedCount) { this.resolvedCount = resolvedCount; }
    public Map<String, Long> getSeverityCounts() { return severityCounts; }
    public void setSeverityCounts(Map<String, Long> severityCounts) { this.severityCounts = severityCounts; }
    public Map<String, Long> getStatusCounts() { return statusCounts; }
    public void setStatusCounts(Map<String, Long> statusCounts) { this.statusCounts = statusCounts; }
}
