package com.aiops.assistant.dto;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工作台聚合统计：按当前登录用户归属聚合，不暴露他人数据。
 * indexStatusCounts 的 key 为知识库存量状态（PENDING/INDEXING/INDEXED/FAILED/DELETING），
 * value 为该状态下的知识库数量；未出现的状态由前端补 0。
 */
public class DashboardStatsResponse {

    private long knowledgeCount;
    private Map<String, Long> indexStatusCounts = new LinkedHashMap<String, Long>();
    private List<DashboardRecentItem> recentKnowledge;

    public long getKnowledgeCount() { return knowledgeCount; }
    public void setKnowledgeCount(long knowledgeCount) { this.knowledgeCount = knowledgeCount; }
    public Map<String, Long> getIndexStatusCounts() { return indexStatusCounts; }
    public void setIndexStatusCounts(Map<String, Long> indexStatusCounts) { this.indexStatusCounts = indexStatusCounts; }
    public List<DashboardRecentItem> getRecentKnowledge() { return recentKnowledge; }
    public void setRecentKnowledge(List<DashboardRecentItem> recentKnowledge) { this.recentKnowledge = recentKnowledge; }
}
