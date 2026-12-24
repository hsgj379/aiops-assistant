package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.AiException;
import com.aiops.assistant.config.DiagnosisProperties;
import com.aiops.assistant.dto.AiDiagnoseResponse;
import com.aiops.assistant.entity.Alert;
import com.aiops.assistant.entity.DiagnosisResult;
import com.aiops.assistant.repository.AlertRepository;
import com.aiops.assistant.repository.DiagnosisResultRepository;
import com.aiops.assistant.service.AiService;
import com.aiops.assistant.service.AlertService;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DiagnosisServiceImpl 执行所有权 / fencing / 重试 单测（不调用真实 AI）。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DiagnosisServiceImplTest {

    @Mock
    private DiagnosisResultRepository repository;
    @Mock
    private AlertRepository alertRepository;
    @Mock
    private AiService aiService;
    @Mock
    private Executor executor;
    @Mock
    private AlertService alertService;

    private TransactionTemplate txTemplate;
    private DiagnosisProperties props;
    private DiagnosisServiceImpl service;

    @BeforeEach
    @SuppressWarnings({"unchecked", "rawtypes"})
    void setUp() {
        txTemplate = mock(TransactionTemplate.class);
        when(txTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        props = new DiagnosisProperties();
        service = new DiagnosisServiceImpl(repository, alertRepository, aiService,
                new ObjectMapper(), props, txTemplate, executor, alertService);
    }

    @Test
    void success_claimsAndWritesWithFencingToken() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any())).thenReturn(response("qwen-plus"));
        when(repository.completeSuccess(anyLong(), anyString(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any())).thenReturn(1);

        service.executeDiagnosis(1L);

        verify(aiService).diagnose(any(), any());
        ArgumentCaptor<String> token = ArgumentCaptor.forClass(String.class);
        verify(repository).completeSuccess(eq(1L), token.capture(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any());
        assertNotNull(token.getValue());
        assertTrue(token.getValue().length() > 0);
    }

    @Test
    void claimRejected_doesNotCallAi() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(0);
        when(repository.failExhaustedPending(eq(1L), anyString(), any())).thenReturn(0);

        service.executeDiagnosis(1L);

        verifyNoInteractions(aiService);
        verify(repository, never()).completeSuccess(anyLong(), anyString(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any(), any());
    }

    @Test
    void claimRejectedAndExhausted_marksFailedWithoutAi() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(0);
        when(repository.failExhaustedPending(eq(1L), anyString(), any())).thenReturn(1);

        service.executeDiagnosis(1L);

        verify(repository).failExhaustedPending(eq(1L), anyString(), any());
        verifyNoInteractions(aiService);
    }

    @Test
    void staleWorkerSuccess_isDiscarded() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 2)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any())).thenReturn(response("qwen-plus"));
        // 0 行：token 已失效（新 Worker 已接管 / 已 SUCCESS）
        when(repository.completeSuccess(anyLong(), anyString(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any())).thenReturn(0);

        service.executeDiagnosis(1L);

        verify(aiService).diagnose(any(), any());
        // 不得走失败分支覆盖新状态
        verify(repository, never()).completeFailureFinal(anyLong(), anyString(), any(), any(), any());
    }

    @Test
    void retryableFailure_returnsToPendingWithFutureBackoff() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        // 真实上游形态：AiServiceImpl 抛的是中文文案的 AiException(504)，不含英文关键字
        when(aiService.diagnose(any(), any())).thenThrow(new AiException(504, "AI 模型调用超时，请稍后重试"));
        when(repository.completeFailureRetry(anyLong(), anyString(), any(), anyString(), anyString(), any()))
                .thenReturn(1);

        LocalDateTime before = LocalDateTime.now();
        service.executeDiagnosis(1L);

        ArgumentCaptor<LocalDateTime> next = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repository).completeFailureRetry(eq(1L), anyString(), next.capture(),
                contains("AI 模型调用超时"), anyString(), any());
        assertTrue(next.getValue().isAfter(before) || next.getValue().isEqual(before));
        verify(repository, never()).completeFailureFinal(anyLong(), anyString(), any(), any(), any());
    }

    @Test
    void permanentFailure_marksFailedWithoutRetry() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any())).thenThrow(new IllegalArgumentException("invalid 422 param"));
        when(repository.completeFailureFinal(anyLong(), anyString(), any(), anyString(), any()))
                .thenReturn(1);

        service.executeDiagnosis(1L);

        verify(repository).completeFailureFinal(eq(1L), anyString(), any(), anyString(), any());
        verify(repository, never()).completeFailureRetry(anyLong(), anyString(), any(), anyString(), anyString(), any());
    }

    /**
     * 回归：429 限流在上游被映射成 AiException(503, "AI 服务请求过于频繁…")，
     * 文案是中文、状态码在字段里——必须判为可重试。
     */
    @Test
    void rateLimitedAiException_isRetryable() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any()))
                .thenThrow(new AiException(503, "AI 服务请求过于频繁，请稍后重试"));
        when(repository.completeFailureRetry(anyLong(), anyString(), any(), anyString(), anyString(), any()))
                .thenReturn(1);

        service.executeDiagnosis(1L);

        verify(repository).completeFailureRetry(anyLong(), anyString(), any(),
                contains("AI 服务请求过于频繁"), anyString(), any());
        verify(repository, never()).completeFailureFinal(anyLong(), anyString(), any(), any(), any());
    }

    /**
     * 回归：上游把 401/403 包装成 AiException(502) 并带 CODE_AUTH_FAILED。
     * 虽然 502 属于 5xx，但密钥错误重试只会重复失败——必须判为不可重试。
     */
    @Test
    void authFailureAiException_isNotRetryable() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any()))
                .thenThrow(new AiException(502, "AI 服务鉴权失败，请检查服务端密钥配置",
                        AiException.CODE_AUTH_FAILED));
        when(repository.completeFailureFinal(anyLong(), anyString(), any(), anyString(), any()))
                .thenReturn(1);

        service.executeDiagnosis(1L);

        verify(repository).completeFailureFinal(eq(1L), anyString(), any(), anyString(), any());
        verify(repository, never()).completeFailureRetry(anyLong(), anyString(), any(), anyString(), anyString(), any());
    }

    /**
     * 回归：密钥未配置（AiException(503) + CODE_NOT_CONFIGURED）属于配置问题，重试无意义。
     */
    @Test
    void notConfiguredAiException_isNotRetryable() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any()))
                .thenThrow(new AiException(503, "AI 服务未配置：请设置 DASHSCOPE_API_KEY 后重启应用",
                        AiException.CODE_NOT_CONFIGURED));
        when(repository.completeFailureFinal(anyLong(), anyString(), any(), anyString(), any()))
                .thenReturn(1);

        service.executeDiagnosis(1L);

        verify(repository).completeFailureFinal(eq(1L), anyString(), any(), anyString(), any());
        verify(repository, never()).completeFailureRetry(anyLong(), anyString(), any(), anyString(), anyString(), any());
    }

    /**
     * 回归：上游返回内容解析不出合法 JSON（AiException(502) + CODE_INVALID_RESPONSE）。
     * 它是 5xx，但重试大概率重复失败（多为输出截断），且每次重试都烧 token——必须判为不可重试。
     */
    @Test
    void invalidResponseAiException_isNotRetryable() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any()))
                .thenThrow(new AiException(502, "AI 诊断结果格式异常，请稍后重试",
                        AiException.CODE_INVALID_RESPONSE));
        when(repository.completeFailureFinal(anyLong(), anyString(), any(), anyString(), any()))
                .thenReturn(1);

        service.executeDiagnosis(1L);

        verify(repository).completeFailureFinal(eq(1L), anyString(), any(), anyString(), any());
        verify(repository, never()).completeFailureRetry(anyLong(), anyString(), any(), anyString(), anyString(), any());
    }

    @Test
    void retryableButExhausted_fallsBackToFinalFailure() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 3)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any())).thenThrow(new AiException(502, "AI 服务暂时不可用，请稍后重试"));
        when(repository.completeFailureRetry(anyLong(), anyString(), any(), anyString(), anyString(), any()))
                .thenReturn(0);
        when(repository.completeFailureFinal(anyLong(), anyString(), any(), anyString(), any()))
                .thenReturn(1);

        service.executeDiagnosis(1L);

        verify(repository).completeFailureRetry(anyLong(), anyString(), any(), anyString(), anyString(), any());
        verify(repository).completeFailureFinal(anyLong(), anyString(), any(), anyString(), any());
    }

    @Test
    void staleWorkerFailure_doesNotOverwriteNewSuccess() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 2)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any())).thenThrow(new AiException(504, "AI 模型调用超时，请稍后重试"));
        // token 已失效：重试与终态更新均为 0 行
        when(repository.completeFailureRetry(anyLong(), anyString(), any(), anyString(), anyString(), any()))
                .thenReturn(0);
        when(repository.completeFailureFinal(anyLong(), anyString(), any(), anyString(), any()))
                .thenReturn(0);

        service.executeDiagnosis(1L);

        verify(repository).completeFailureRetry(anyLong(), anyString(), any(), anyString(), anyString(), any());
        verify(repository).completeFailureFinal(anyLong(), anyString(), any(), anyString(), any());
    }

    @Test
    void manualDiagnose_insertSucceeds_returnsNewTask() {
        Alert alert = new Alert();
        alert.setId(9L);
        when(alertRepository.findById(9L)).thenReturn(Optional.of(alert));
        when(repository.insertPendingIfAbsent(eq(9L), eq(7L), eq("MANUAL"), eq(3))).thenReturn(1);
        when(repository.findFirstByAlertIdAndStatusInOrderByCreatedAtDesc(eq(9L), anyList()))
                .thenReturn(Optional.of(snapshot(50L, 9L, 0)));

        // 影响行数不参与业务分支；无论返回何值都返回当前活跃任务
        assertEquals(50L, service.manualDiagnose(9L, 7L).getId());

        verify(repository).insertPendingIfAbsent(9L, 7L, "MANUAL", 3);
        verify(executor).execute(any());
    }

    @Test
    void manualDiagnose_duplicateKey_reusesExistingActiveTask() {
        Alert alert = new Alert();
        alert.setId(9L);
        when(alertRepository.findById(9L)).thenReturn(Optional.of(alert));
        // 返回 0 时不得被误解为“创建失败”；仍复用并返回已有活跃任务
        when(repository.insertPendingIfAbsent(eq(9L), eq(7L), eq("MANUAL"), eq(3))).thenReturn(0);
        when(repository.findFirstByAlertIdAndStatusInOrderByCreatedAtDesc(eq(9L), anyList()))
                .thenReturn(Optional.of(snapshot(60L, 9L, 1)));

        assertEquals(60L, service.manualDiagnose(9L, 7L).getId());

        verify(repository).insertPendingIfAbsent(9L, 7L, "MANUAL", 3);
        verify(executor).execute(any());
    }

    @Test
    void manualDiagnose_databaseError_propagatesInsteadOfTreatedAsDuplicate() {
        Alert alert = new Alert();
        alert.setId(9L);
        when(alertRepository.findById(9L)).thenReturn(Optional.of(alert));
        when(repository.insertPendingIfAbsent(eq(9L), eq(7L), eq("MANUAL"), eq(3)))
                .thenThrow(new org.springframework.dao.DataIntegrityViolationException("not null violation"));

        org.junit.jupiter.api.Assertions.assertThrows(
                org.springframework.dao.DataIntegrityViolationException.class,
                () -> service.manualDiagnose(9L, 7L));

        verify(repository, never()).findFirstByAlertIdAndStatusInOrderByCreatedAtDesc(any(), anyList());
    }

    @Test
    void manualDiagnose_passesTriggeringUserAsRagSubject() {
        DiagnosisResult dr = snapshot(1L, 9L, 1);
        dr.setSource("MANUAL");
        dr.setCreatorId(7L);
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(dr));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any())).thenReturn(response("qwen-plus"));
        when(repository.completeSuccess(anyLong(), anyString(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any())).thenReturn(1);

        service.executeDiagnosis(1L);

        ArgumentCaptor<Long> subject = ArgumentCaptor.forClass(Long.class);
        verify(aiService).diagnose(any(), subject.capture());
        assertEquals(Long.valueOf(7L), subject.getValue());
    }

    @Test
    void autoDiagnose_usesAlertCreatorIdAsRagSubject() {
        Alert alert = new Alert();
        alert.setCreatorId(7L);
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(alert));
        when(aiService.diagnose(any(), any())).thenReturn(response("qwen-plus"));
        when(repository.completeSuccess(anyLong(), anyString(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any())).thenReturn(1);

        service.executeDiagnosis(1L);

        ArgumentCaptor<Long> subject = ArgumentCaptor.forClass(Long.class);
        verify(aiService).diagnose(any(), subject.capture());
        assertEquals(Long.valueOf(7L), subject.getValue());
    }

    @Test
    void autoDiagnoseWithoutAlertOwner_fallsBackToConfiguredSubject() {
        props.setKnowledgeSubjectUserId("8");
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any())).thenReturn(response("qwen-plus"));
        when(repository.completeSuccess(anyLong(), anyString(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any())).thenReturn(1);

        service.executeDiagnosis(1L);

        ArgumentCaptor<Long> subject = ArgumentCaptor.forClass(Long.class);
        verify(aiService).diagnose(any(), subject.capture());
        assertEquals(Long.valueOf(8L), subject.getValue());
    }

    @Test
    void autoDiagnoseWithoutOwner_fallsBackToPublicOnlySubjectNull() {
        props.setKnowledgeSubjectUserId(null); // String 承载：null/空白 = 只检索公共库
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any())).thenReturn(response("qwen-plus"));
        when(repository.completeSuccess(anyLong(), anyString(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any())).thenReturn(1);

        service.executeDiagnosis(1L);

        ArgumentCaptor<Long> subject = ArgumentCaptor.forClass(Long.class);
        verify(aiService).diagnose(any(), subject.capture());
        assertNull(subject.getValue());
    }

    @Test
    void rateLimitedFailure_respectsRetryAfterAsBackoffFloor() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        when(aiService.diagnose(any(), any())).thenThrow(
                new AiException(429, "AI 服务请求过于频繁，请稍后重试",
                        AiException.CODE_RATE_LIMITED, 15_000L));
        when(repository.completeFailureRetry(anyLong(), anyString(), any(), anyString(), anyString(), any()))
                .thenReturn(1);

        LocalDateTime before = LocalDateTime.now();
        service.executeDiagnosis(1L);

        ArgumentCaptor<LocalDateTime> next = ArgumentCaptor.forClass(LocalDateTime.class);
        verify(repository).completeFailureRetry(eq(1L), anyString(), next.capture(),
                anyString(), anyString(), any());
        // 退避不得早于 Retry-After 建议的 15 秒（留 1 秒时钟偏差余量）
        assertTrue(next.getValue().isAfter(before.plusSeconds(14)));
        verify(repository, never()).completeFailureFinal(anyLong(), anyString(), any(), any(), any());
    }

    private static DiagnosisResult snapshot(Long id, Long alertId, int attempts) {
        DiagnosisResult dr = new DiagnosisResult();
        dr.setId(id);
        dr.setAlertId(alertId);
        dr.setAttempts(attempts);
        dr.setMaxAttempts(3);
        dr.setStatus("RUNNING");
        return dr;
    }

    @Test
    void success_persistsPromptAndCompletionTokens() {
        when(repository.claimPending(eq(1L), anyString(), any())).thenReturn(1);
        when(repository.findById(1L)).thenReturn(Optional.of(snapshot(1L, 9L, 1)));
        when(alertRepository.findById(9L)).thenReturn(Optional.of(new Alert()));
        AiDiagnoseResponse aiResponse = response("qwen-plus");
        aiResponse.setPromptTokens(520);
        aiResponse.setCompletionTokens(180);
        when(aiService.diagnose(any(), any())).thenReturn(aiResponse);
        when(repository.completeSuccess(anyLong(), anyString(), any(), any(), any(), any(), any(),
                any(), any(), any(), any(), any(), any(), any())).thenReturn(1);

        service.executeDiagnosis(1L);

        verify(repository).completeSuccess(eq(1L), anyString(), any(), any(), any(), any(), any(),
                any(), any(), any(), eq(520), eq(180), any(), any());
    }

    private static AiDiagnoseResponse response(String model) {
        AiDiagnoseResponse r = new AiDiagnoseResponse();
        r.setModel(model);
        r.setSummary("summary");
        return r;
    }
}
