package com.aiops.assistant.service.impl;

import com.aiops.assistant.repository.AlertRepository;
import com.aiops.assistant.repository.IncidentRepository;
import com.aiops.assistant.service.IncidentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.Arrays;
import java.util.Collections;

import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Incident 对账调度：三类残留在同一轮里都要被收敛。
 *
 * <p>重点是第二类——"告警活跃、但绑定的 Incident 已 RESOLVED"。
 * 只查"从未绑定 Incident"的告警会漏掉它，导致抖动告警永久挂在已恢复的 Incident 上。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class IncidentReconciliationSchedulerTest {

    @Mock
    private AlertRepository alertRepository;
    @Mock
    private IncidentRepository incidentRepository;
    @Mock
    private IncidentService incidentService;

    private IncidentReconciliationScheduler scheduler;

    @BeforeEach
    void setUp() {
        scheduler = new IncidentReconciliationScheduler(alertRepository, incidentRepository,
                incidentService, 200);
    }

    @Test
    void reconcileRepairsUnboundAlertsReopensStaleBindingsAndClosesStaleIncidents() {
        when(alertRepository.findActiveAlertIdsWithoutIncident(anyInt()))
                .thenReturn(Collections.singletonList(11L));
        when(alertRepository.findActiveAlertIdsBoundToInactiveIncident(anyInt()))
                .thenReturn(Arrays.asList(12L, 13L));
        when(incidentRepository.findActiveIncidentIdsWithoutActiveAlerts(anyInt()))
                .thenReturn(Collections.singletonList(21L));
        when(incidentService.closeIfNoActiveAlerts(21L)).thenReturn(true);

        scheduler.reconcile();

        // 未绑定 → 重新聚合；已绑定但 Incident 终态 → 同一入口重新打开
        verify(incidentService).onAlertFiring(11L);
        verify(incidentService).onAlertFiring(12L);
        verify(incidentService).onAlertFiring(13L);
        verify(incidentService).closeIfNoActiveAlerts(21L);
    }

    @Test
    void oneFailureDoesNotAbortTheRestOfTheBatch() {
        when(alertRepository.findActiveAlertIdsWithoutIncident(anyInt()))
                .thenReturn(Arrays.asList(11L, 12L));
        when(alertRepository.findActiveAlertIdsBoundToInactiveIncident(anyInt()))
                .thenReturn(Collections.<Long>emptyList());
        when(incidentRepository.findActiveIncidentIdsWithoutActiveAlerts(anyInt()))
                .thenReturn(Collections.<Long>emptyList());
        org.mockito.Mockito.doThrow(new IllegalStateException("db hiccup"))
                .when(incidentService).onAlertFiring(11L);

        scheduler.reconcile();

        // 单条失败被吞掉（记录日志），同批其余告警仍然继续处理
        verify(incidentService).onAlertFiring(12L);
        verify(incidentService, never()).closeIfNoActiveAlerts(anyLong());
    }
}
