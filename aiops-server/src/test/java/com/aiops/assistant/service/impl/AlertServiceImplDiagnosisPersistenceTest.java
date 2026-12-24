package com.aiops.assistant.service.impl;

import com.aiops.assistant.config.DiagnosisProperties;
import com.aiops.assistant.dto.AlertmanagerWebhookPayload;
import com.aiops.assistant.entity.Alert;
import com.aiops.assistant.event.AlertFiringEvent;
import com.aiops.assistant.event.AlertResolvedEvent;
import com.aiops.assistant.repository.AlertRepository;
import com.aiops.assistant.repository.DiagnosisResultRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证：诊断任务在 Alert 业务方法（同一事务）内创建，事件仅用于唤醒。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class AlertServiceImplDiagnosisPersistenceTest {

    @Mock
    private AlertRepository alertRepository;
    @Mock
    private DiagnosisResultRepository diagnosisResultRepository;
    @Mock
    private ApplicationEventPublisher eventPublisher;
    @Mock
    private PlatformTransactionManager transactionManager;

    private AlertServiceImpl service;

    @BeforeEach
    void setUp() {
        DiagnosisProperties props = new DiagnosisProperties();
        service = new AlertServiceImpl(alertRepository, diagnosisResultRepository, props,
                new ObjectMapper(), eventPublisher, transactionManager);
    }

    @Test
    void firingAlert_createsPendingDiagnosisInSameBusinessMethod() {
        AlertmanagerWebhookPayload.AlertItem item = item("firing", "fp-1");
        when(alertRepository.findByFingerprintForUpdate("fp-1")).thenReturn(Optional.empty());
        when(alertRepository.save(any(Alert.class))).thenAnswer(invocation -> {
            Alert saved = invocation.getArgument(0);
            saved.setId(11L);
            return saved;
        });
        // 影响行数不参与业务分支：返回 0（CLIENT_FOUND_ROWS 下的“复用”场景）
        // 也必须不抛异常，并继续发布唤醒事件。
        when(diagnosisResultRepository.insertPendingIfAbsent(eq(11L), isNull(), eq("AUTO"), eq(3)))
                .thenReturn(0);

        service.handleAlertItem(item, "{}");

        verify(diagnosisResultRepository).insertPendingIfAbsent(eq(11L), isNull(), eq("AUTO"), eq(3));
        verify(eventPublisher).publishEvent(any(AlertFiringEvent.class));
    }

    @Test
    void firingAlert_propagatesDatabaseErrorSoAutoFailureIsVisible() {
        AlertmanagerWebhookPayload.AlertItem item = item("firing", "fp-3");
        when(alertRepository.findByFingerprintForUpdate("fp-3")).thenReturn(Optional.empty());
        when(alertRepository.save(any(Alert.class))).thenAnswer(invocation -> {
            Alert saved = invocation.getArgument(0);
            saved.setId(13L);
            return saved;
        });
        when(diagnosisResultRepository.insertPendingIfAbsent(anyLong(), any(), any(), eq(3)))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("not null violation"));

        org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.dao.DataIntegrityViolationException.class,
                () -> service.handleAlertItem(item, "{}"));

        verify(eventPublisher, never()).publishEvent(any(AlertFiringEvent.class));
    }

    @Test
    void resolvedAlert_doesNotCreateDiagnosis() {
        AlertmanagerWebhookPayload.AlertItem item = item("resolved", "fp-2");
        when(alertRepository.findByFingerprintForUpdate("fp-2")).thenReturn(Optional.empty());
        when(alertRepository.save(any(Alert.class))).thenAnswer(invocation -> {
            Alert saved = invocation.getArgument(0);
            saved.setId(12L);
            return saved;
        });

        service.handleAlertItem(item, "{}");

        verify(diagnosisResultRepository, never())
                .insertPendingIfAbsent(anyLong(), any(), any(), eq(3));
        verify(eventPublisher).publishEvent(any(AlertResolvedEvent.class));
        verify(eventPublisher, never()).publishEvent(any(AlertFiringEvent.class));
    }

    @Test
    void ingest_normalizesSeverityToUppercaseAndAliasesWarningToWarn() {
        AlertmanagerWebhookPayload.AlertItem criticalItem = item("firing", "fp-sev-1");
        Map<String, String> criticalLabels = new LinkedHashMap<String, String>();
        criticalLabels.put("alertname", "HighCPU");
        criticalLabels.put("severity", "critical");
        criticalItem.setLabels(criticalLabels);
        when(alertRepository.findByFingerprintForUpdate("fp-sev-1")).thenReturn(Optional.empty());
        when(alertRepository.save(any(Alert.class))).thenAnswer(invocation -> {
            Alert saved = invocation.getArgument(0);
            saved.setId(21L);
            return saved;
        });
        when(diagnosisResultRepository.insertPendingIfAbsent(anyLong(), any(), any(), anyInt()))
                .thenReturn(1);

        service.handleAlertItem(criticalItem, "{}");

        ArgumentCaptor<Alert> saved = ArgumentCaptor.forClass(Alert.class);
        verify(alertRepository).save(saved.capture());
        assertEquals("CRITICAL", saved.getValue().getSeverity());

        AlertmanagerWebhookPayload.AlertItem warningItem = item("firing", "fp-sev-2");
        Map<String, String> warningLabels = new LinkedHashMap<String, String>();
        warningLabels.put("alertname", "HighCPU");
        warningLabels.put("severity", "warning");
        warningItem.setLabels(warningLabels);
        when(alertRepository.findByFingerprintForUpdate("fp-sev-2")).thenReturn(Optional.empty());

        service.handleAlertItem(warningItem, "{}");

        verify(alertRepository, org.mockito.Mockito.times(2)).save(saved.capture());
        assertEquals("WARN", saved.getValue().getSeverity());
    }

    @Test
    void list_normalizesSeverityFilterToMatchStoredCanonicalValue() {
        when(alertRepository.findVisibleByFilters(eq(7L), eq("CRITICAL"), isNull(), isNull(), any()))
                .thenReturn(org.springframework.data.domain.Page.empty());

        service.list(7L, "critical", null, null, null);

        verify(alertRepository).findVisibleByFilters(eq(7L), eq("CRITICAL"), isNull(), isNull(), any());
    }

    /**
     * 统计口径回归：库里同时存在历史值 "critical" 与规范值 "CRITICAL" 时，
     * severityCounts 必须按规范值合并成一个键，而不是出现 CRITICAL/critical 两个键
     * （2026-12-24 实测告警统计接口因此返回大小写重复键）。
     */
    @Test
    void stats_mergesLegacyLowerCaseSeverityIntoCanonicalKey() {
        when(alertRepository.countVisibleByStatus(7L, "FIRING")).thenReturn(3L);
        when(alertRepository.countVisibleByStatus(7L, "ACKED")).thenReturn(1L);
        when(alertRepository.countVisibleByStatus(7L, "RESOLVED")).thenReturn(0L);
        when(alertRepository.countVisibleByStatus(7L, "CLOSED")).thenReturn(0L);

        java.util.List<Object[]> rows = new java.util.ArrayList<Object[]>();
        rows.add(new Object[]{"CRITICAL", 2L});
        rows.add(new Object[]{"critical", 1L});
        rows.add(new Object[]{"warning", 1L});
        when(alertRepository.countSeverityGroupVisible(7L)).thenReturn(rows);

        com.aiops.assistant.dto.AlertStatsResponse stats = service.stats(7L);

        assertEquals(4L, stats.getTotal());
        assertEquals(2L + 1L, stats.getSeverityCounts().get("CRITICAL").longValue());
        assertEquals(1L, stats.getSeverityCounts().get("WARN").longValue());
        org.junit.jupiter.api.Assertions.assertFalse(stats.getSeverityCounts().containsKey("critical"));
        org.junit.jupiter.api.Assertions.assertFalse(stats.getSeverityCounts().containsKey("warning"));
    }

    @Test
    void acknowledge_resolvedAlertThrowsConflictNotIllegalArgument() {
        Alert resolved = new Alert();
        resolved.setId(33L);
        resolved.setStatus("RESOLVED");
        when(alertRepository.findById(33L)).thenReturn(Optional.of(resolved));

        org.junit.jupiter.api.Assertions.assertThrows(com.aiops.assistant.common.ConflictException.class,
                () -> service.acknowledge(33L, 7L));

        verify(alertRepository, never()).save(any(Alert.class));
    }

    @Test
    void repeatedFiringNotification_doesNotCreateSecondDiagnosisOrEvent() {
        // 已是 FIRING 的告警再次收到 firing：不是跃迁，不重复建诊断任务、不重复唤醒（避免重复消耗 AI token）
        Alert existing = new Alert();
        existing.setId(41L);
        existing.setStatus("FIRING");
        when(alertRepository.findByFingerprintForUpdate("fp-r1")).thenReturn(Optional.of(existing));
        when(alertRepository.saveAndFlush(any(Alert.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.handleAlertItem(item("firing", "fp-r1"), "{}");

        verify(diagnosisResultRepository, never()).insertPendingIfAbsent(anyLong(), any(), any(), anyInt());
        verify(eventPublisher, never()).publishEvent(any(AlertFiringEvent.class));
    }

    @Test
    void firingAfterResolved_transitionsAgainAndCreatesDiagnosis() {
        // 抖动告警（RESOLVED -> FIRING）必须重新建任务并唤醒 Incident 重开
        Alert existing = new Alert();
        existing.setId(42L);
        existing.setStatus("RESOLVED");
        when(alertRepository.findByFingerprintForUpdate("fp-r2")).thenReturn(Optional.of(existing));
        when(alertRepository.saveAndFlush(any(Alert.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.handleAlertItem(item("firing", "fp-r2"), "{}");

        verify(diagnosisResultRepository).insertPendingIfAbsent(eq(42L), isNull(), eq("AUTO"), eq(3));
        verify(eventPublisher).publishEvent(any(AlertFiringEvent.class));
    }

    @Test
    void overlongFingerprint_isRejectedInsteadOfTruncated() {
        // 幂等键被截断会导致"同一告警换 key"，必须判为非法数据而不是静默截断
        String longFingerprint = repeat('a', AlertServiceImpl.COL_FINGERPRINT + 1);

        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> service.handleAlertItem(item("firing", longFingerprint), "{}"));

        verify(alertRepository, never()).save(any(Alert.class));
    }

    @Test
    void oversizedTextFields_areTruncatedToSchemaColumnWidth() {
        AlertmanagerWebhookPayload.AlertItem wide = item("firing", "fp-wide");
        Map<String, String> labels = new LinkedHashMap<String, String>();
        labels.put("alertname", repeat('n', 400));
        labels.put("severity", repeat('s', 40));
        wide.setLabels(labels);
        Map<String, String> annotations = new LinkedHashMap<String, String>();
        annotations.put("description", repeat('d', 2000));
        wide.setAnnotations(annotations);
        when(alertRepository.findByFingerprintForUpdate("fp-wide")).thenReturn(Optional.empty());
        when(alertRepository.save(any(Alert.class))).thenAnswer(invocation -> {
            Alert saved = invocation.getArgument(0);
            saved.setId(51L);
            return saved;
        });

        service.handleAlertItem(wide, "{}");

        ArgumentCaptor<Alert> saved = ArgumentCaptor.forClass(Alert.class);
        verify(alertRepository).save(saved.capture());
        assertEquals(AlertServiceImpl.COL_NAME, saved.getValue().getName().length());
        assertEquals(AlertServiceImpl.COL_MESSAGE, saved.getValue().getMessage().length());
        assertEquals(AlertServiceImpl.COL_SEVERITY, saved.getValue().getSeverity().length());
        assertEquals("fp-wide", saved.getValue().getFingerprint());
    }

    @Test
    void acknowledge_closedAlertThrowsConflict() {
        Alert closed = new Alert();
        closed.setId(34L);
        closed.setStatus("CLOSED");
        when(alertRepository.findById(34L)).thenReturn(Optional.of(closed));

        org.junit.jupiter.api.Assertions.assertThrows(com.aiops.assistant.common.ConflictException.class,
                () -> service.acknowledge(34L, 7L));
    }

    @Test
    void updatePath_alsoTruncatesOversizedStoredFields() {
        // 更新路径不能出现"新建能截断、后续同名推送带着超长旧值入库就失败"的不对称
        Alert existing = new Alert();
        existing.setId(61L);
        existing.setStatus("FIRING");
        existing.setSeverity(repeat('s', 40));
        existing.setName(repeat('n', 400));
        existing.setMessage(repeat('d', 3000));
        when(alertRepository.findByFingerprintForUpdate("fp-upd")).thenReturn(Optional.of(existing));
        when(alertRepository.saveAndFlush(any(Alert.class))).thenAnswer(invocation -> invocation.getArgument(0));

        service.handleAlertItem(item("firing", "fp-upd"), "{}");

        ArgumentCaptor<Alert> saved = ArgumentCaptor.forClass(Alert.class);
        verify(alertRepository).saveAndFlush(saved.capture());
        assertEquals(AlertServiceImpl.COL_NAME, saved.getValue().getName().length());
        assertEquals(AlertServiceImpl.COL_MESSAGE, saved.getValue().getMessage().length());
        assertEquals(AlertServiceImpl.COL_SEVERITY, saved.getValue().getSeverity().length());
    }

    private static String repeat(char c, int count) {
        StringBuilder sb = new StringBuilder(count);
        for (int i = 0; i < count; i++) {
            sb.append(c);
        }
        return sb.toString();
    }

    private static AlertmanagerWebhookPayload.AlertItem item(String status, String fingerprint) {
        AlertmanagerWebhookPayload.AlertItem item = new AlertmanagerWebhookPayload.AlertItem();
        item.setStatus(status);
        item.setFingerprint(fingerprint);
        item.setLabels(Collections.singletonMap("alertname", "HighCPU"));
        return item;
    }
}
