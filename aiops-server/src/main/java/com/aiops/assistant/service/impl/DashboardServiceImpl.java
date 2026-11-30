package com.aiops.assistant.service.impl;

import com.aiops.assistant.dto.DashboardRecentItem;
import com.aiops.assistant.dto.DashboardStatsResponse;
import com.aiops.assistant.entity.KnowledgeBase;
import com.aiops.assistant.repository.KnowledgeBaseRepository;
import com.aiops.assistant.service.DashboardService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 工作台统计聚合实现。
 * 严格按 creatorId 过滤，不跨用户聚合；仅做只读查询，不修改第四阶段核心逻辑。
 */
@Service
public class DashboardServiceImpl implements DashboardService {

    private final KnowledgeBaseRepository knowledgeBaseRepository;

    public DashboardServiceImpl(KnowledgeBaseRepository knowledgeBaseRepository) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
    }

    @Override
    @Transactional(readOnly = true)
    public DashboardStatsResponse stats(Long userId) {
        DashboardStatsResponse response = new DashboardStatsResponse();

        response.setKnowledgeCount(knowledgeBaseRepository.countByCreatorId(userId));

        Map<String, Long> statusCounts = new LinkedHashMap<String, Long>();
        // 预置前端可能关心的全部状态，未出现的补 0，避免前端再做空值判断
        statusCounts.put("PENDING", 0L);
        statusCounts.put("INDEXING", 0L);
        statusCounts.put("INDEXED", 0L);
        statusCounts.put("FAILED", 0L);
        statusCounts.put("DELETING", 0L);
        for (Object[] row : knowledgeBaseRepository.countGroupByIndexStatus(userId)) {
            String status = (String) row[0];
            Long count = (Long) row[1];
            statusCounts.put(status, count == null ? 0L : count);
        }
        response.setIndexStatusCounts(statusCounts);

        List<DashboardRecentItem> recent = new ArrayList<DashboardRecentItem>();
        for (KnowledgeBase kb : knowledgeBaseRepository.findTop5ByCreatorIdOrderByUpdatedAtDesc(userId)) {
            DashboardRecentItem item = new DashboardRecentItem();
            item.setId(kb.getId());
            item.setTitle(kb.getTitle());
            item.setIndexStatus(kb.getIndexStatus());
            item.setActiveRevision(kb.getActiveRevision());
            item.setUpdatedAt(kb.getUpdatedAt());
            recent.add(item);
        }
        response.setRecentKnowledge(recent);

        return response;
    }
}
