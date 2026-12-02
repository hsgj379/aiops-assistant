package com.aiops.assistant.service.impl;

import com.aiops.assistant.config.DiagnosisProperties;
import com.aiops.assistant.entity.DiagnosisResult;
import com.aiops.assistant.repository.DiagnosisResultRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 恢复调度器单测：超时收敛（含最大次数）、待办枚举、不自行领取。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DiagnosisResultRecoverySchedulerTest {

    @Mock
    private DiagnosisResultRepository repo;
    @Mock
    private DiagnosisServiceImpl diagnosisService;

    private TransactionTemplate txTemplate;
    private DiagnosisResultRecoveryScheduler scheduler;

    @BeforeEach
    @SuppressWarnings({"unchecked", "rawtypes"})
    void setUp() {
        txTemplate = mock(TransactionTemplate.class);
        doAnswer(invocation -> {
            Consumer<TransactionStatus> consumer = invocation.getArgument(0);
            consumer.accept(mock(TransactionStatus.class));
            return null;
        }).when(txTemplate).executeWithoutResult(any());
        DiagnosisProperties props = new DiagnosisProperties();
        props.setRunTimeoutMs(300000L);
        props.setRetryBackoffBaseMs(30000L);
        scheduler = new DiagnosisResultRecoveryScheduler(repo, props, txTemplate, diagnosisService);
    }

    @Test
    void staleRunning_resetToPendingWithBackoff() {
        DiagnosisResult stale = task(5L, "RUNNING", 1, 3);
        when(repo.findTop10ByStatusAndUpdatedAtBeforeOrderByIdAsc(eq("RUNNING"), any()))
                .thenReturn(Collections.singletonList(stale));
        when(repo.failExhaustedStaleRunning(any(), any(), anyString(), any())).thenReturn(0);
        when(repo.resetStaleRunning(any(), any(), any(), anyString())).thenReturn(1);
        when(repo.findTop10ByStatusAndNextRetryAtReady(anyString(), any(), any(Pageable.class)))
                .thenReturn(Collections.emptyList());

        LocalDateTime before = LocalDateTime.now();
        scheduler.recover();

        ArgumentCaptor<LocalDateTime> nextRetry = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repo).resetStaleRunning(eq(5L), any(), nextRetry.capture(), anyString());
        assertTrue(nextRetry.getValue().isAfter(before));
        verify(diagnosisService, never()).executeDiagnosisAsync(any());
    }

    @Test
    void staleRunningExhausted_marksFailedWithoutReset() {
        DiagnosisResult stale = task(6L, "RUNNING", 3, 3);
        when(repo.findTop10ByStatusAndUpdatedAtBeforeOrderByIdAsc(eq("RUNNING"), any()))
                .thenReturn(Collections.singletonList(stale));
        when(repo.failExhaustedStaleRunning(eq(6L), any(), anyString(), any())).thenReturn(1);
        when(repo.findTop10ByStatusAndNextRetryAtReady(anyString(), any(), any(Pageable.class)))
                .thenReturn(Collections.emptyList());

        scheduler.recover();

        verify(repo).failExhaustedStaleRunning(eq(6L), any(), anyString(), any());
        verify(repo, never()).resetStaleRunning(any(), any(), any(), anyString());
    }

    @Test
    void pendingExhausted_marksFailedWithoutSubmit() {
        when(repo.findTop10ByStatusAndUpdatedAtBeforeOrderByIdAsc(eq("RUNNING"), any()))
                .thenReturn(Collections.emptyList());
        DiagnosisResult pending = task(7L, "PENDING", 3, 3);
        when(repo.findTop10ByStatusAndNextRetryAtReady(eq("PENDING"), any(), any(Pageable.class)))
                .thenReturn(Collections.singletonList(pending));
        when(repo.failExhaustedPending(eq(7L), anyString(), any())).thenReturn(1);

        scheduler.recover();

        verify(repo).failExhaustedPending(eq(7L), anyString(), any());
        verify(diagnosisService, never()).executeDiagnosisAsync(any());
    }

    @Test
    void pendingReady_submitsToUnifiedEntry() {
        when(repo.findTop10ByStatusAndUpdatedAtBeforeOrderByIdAsc(eq("RUNNING"), any()))
                .thenReturn(Collections.emptyList());
        when(repo.findTop10ByStatusAndNextRetryAtReady(eq("PENDING"), any(), any(Pageable.class)))
                .thenReturn(Arrays.asList(task(8L, "PENDING", 1, 3), task(9L, "PENDING", 0, 3)));

        scheduler.recover();

        verify(diagnosisService).executeDiagnosisAsync(8L);
        verify(diagnosisService).executeDiagnosisAsync(9L);
        verify(repo, never()).claimPending(any(), anyString(), any());
    }

    private static DiagnosisResult task(Long id, String status, int attempts, int maxAttempts) {
        DiagnosisResult dr = new DiagnosisResult();
        dr.setId(id);
        dr.setAlertId(100L + id);
        dr.setStatus(status);
        dr.setAttempts(attempts);
        dr.setMaxAttempts(maxAttempts);
        return dr;
    }
}
