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

    private AlertServiceImpl service;

    @BeforeEach
    void setUp() {
        DiagnosisProperties props = new DiagnosisProperties();
        service = new AlertServiceImpl(alertRepository, diagnosisResultRepository, props,
                new ObjectMapper(), eventPublisher);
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

    private static AlertmanagerWebhookPayload.AlertItem item(String status, String fingerprint) {
        AlertmanagerWebhookPayload.AlertItem item = new AlertmanagerWebhookPayload.AlertItem();
        item.setStatus(status);
        item.setFingerprint(fingerprint);
        item.setLabels(Collections.singletonMap("alertname", "HighCPU"));
        return item;
    }
}
