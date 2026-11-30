package com.aiops.assistant.service.impl;

import com.aiops.assistant.dto.DashboardStatsResponse;
import com.aiops.assistant.entity.KnowledgeBase;
import com.aiops.assistant.repository.KnowledgeBaseRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Arrays;
import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DashboardServiceImplTest {

    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;

    @InjectMocks
    private DashboardServiceImpl dashboardService;

    @Test
    void stats_aggregatesByCreatorAndBackfillsMissingStatuses() {
        when(knowledgeBaseRepository.countByCreatorId(1L)).thenReturn(3L);
        when(knowledgeBaseRepository.countGroupByIndexStatus(1L)).thenReturn(Arrays.asList(
                new Object[]{"INDEXED", 2L},
                new Object[]{"FAILED", 1L}
        ));
        KnowledgeBase kb = new KnowledgeBase();
        kb.setId(10L);
        kb.setTitle("runbook");
        kb.setIndexStatus("INDEXED");
        kb.setActiveRevision(5L);
        when(knowledgeBaseRepository.findTop5ByCreatorIdOrderByUpdatedAtDesc(1L)).thenReturn(Collections.singletonList(kb));

        DashboardStatsResponse response = dashboardService.stats(1L);

        assertEquals(3L, response.getKnowledgeCount());
        assertEquals(2L, response.getIndexStatusCounts().get("INDEXED"));
        assertEquals(1L, response.getIndexStatusCounts().get("FAILED"));
        // 未出现的状态必须补 0，避免前端空值判断
        assertEquals(0L, response.getIndexStatusCounts().get("PENDING"));
        assertEquals(0L, response.getIndexStatusCounts().get("INDEXING"));
        assertEquals(0L, response.getIndexStatusCounts().get("DELETING"));
        assertEquals(1, response.getRecentKnowledge().size());
        assertEquals(10L, response.getRecentKnowledge().get(0).getId());
        assertEquals("runbook", response.getRecentKnowledge().get(0).getTitle());
        assertEquals(5L, response.getRecentKnowledge().get(0).getActiveRevision());
    }

    @Test
    void stats_emptyUserStillReturnsAllStatusKeys() {
        when(knowledgeBaseRepository.countByCreatorId(2L)).thenReturn(0L);
        when(knowledgeBaseRepository.countGroupByIndexStatus(2L)).thenReturn(Collections.emptyList());
        when(knowledgeBaseRepository.findTop5ByCreatorIdOrderByUpdatedAtDesc(2L)).thenReturn(Collections.emptyList());

        DashboardStatsResponse response = dashboardService.stats(2L);

        assertEquals(0L, response.getKnowledgeCount());
        assertNotNull(response.getIndexStatusCounts());
        assertEquals(5, response.getIndexStatusCounts().size());
        assertEquals(0, response.getRecentKnowledge().size());
    }
}
