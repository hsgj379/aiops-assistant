package com.aiops.assistant.service.impl;

import com.aiops.assistant.config.DiagnosisProperties;
import com.aiops.assistant.dto.DiagnosisResultResponse;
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
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collections;
import java.util.concurrent.Executor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 诊断历史可见性单测。
 *
 * <p>口径与 Alert / Incident 一致：{@code creator_id IS NULL}（Webhook 自动诊断，归系统）
 * 对登录用户可见，他人私有记录不可见。这里断言服务层确实走「可见范围」查询，
 * 且状态过滤与空状态回退都不会退回只按 creator_id 过滤的旧口径。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class DiagnosisHistoryVisibilityTest {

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

    private DiagnosisServiceImpl service;

    @BeforeEach
    @SuppressWarnings({"unchecked", "rawtypes"})
    void setUp() {
        TransactionTemplate txTemplate = mock(TransactionTemplate.class);
        when(txTemplate.execute(any())).thenAnswer(invocation -> {
            TransactionCallback callback = invocation.getArgument(0);
            return callback.doInTransaction(mock(TransactionStatus.class));
        });
        service = new DiagnosisServiceImpl(repository, alertRepository, aiService,
                new ObjectMapper(), new DiagnosisProperties(), txTemplate, executor, alertService);
    }

    @Test
    void withoutStatus_usesVisibleQuery_andKeepsSystemRecords() {
        when(repository.findVisibleByCreatorIdOrderByCreatedAtDesc(eq(7L), any(Pageable.class)))
                .thenReturn(pageOf(systemDiagnosis(1L)));

        Page<DiagnosisResultResponse> result = service.history(7L, null, PageRequest.of(0, 20));

        assertEquals(1, result.getTotalElements());
        assertNull(result.getContent().get(0).getCreatorId(), "系统自动诊断的 creatorId 应为空且仍然可见");
        verify(repository, never())
                .findVisibleByCreatorIdAndStatusOrderByCreatedAtDesc(anyLong(), anyString(), any());
    }

    @Test
    void withStatus_passesStatusToVisibleQuery() {
        when(repository.findVisibleByCreatorIdAndStatusOrderByCreatedAtDesc(eq(7L), eq("SUCCESS"), any(Pageable.class)))
                .thenReturn(pageOf(systemDiagnosis(2L)));

        service.history(7L, "SUCCESS", PageRequest.of(0, 20));

        ArgumentCaptor<String> status = ArgumentCaptor.forClass(String.class);
        verify(repository).findVisibleByCreatorIdAndStatusOrderByCreatedAtDesc(eq(7L), status.capture(), any(Pageable.class));
        assertEquals("SUCCESS", status.getValue());
    }

    @Test
    void blankStatus_fallsBackToUnfilteredVisibleQuery() {
        when(repository.findVisibleByCreatorIdOrderByCreatedAtDesc(eq(7L), any(Pageable.class)))
                .thenReturn(pageOf(systemDiagnosis(3L)));

        service.history(7L, "   ", PageRequest.of(0, 20));

        verify(repository).findVisibleByCreatorIdOrderByCreatedAtDesc(eq(7L), any(Pageable.class));
        verify(repository, never())
                .findVisibleByCreatorIdAndStatusOrderByCreatedAtDesc(anyLong(), anyString(), any());
    }

    @Test
    void nullPageable_defaultsToFirstPageOf20() {
        when(repository.findVisibleByCreatorIdOrderByCreatedAtDesc(eq(7L), any(Pageable.class)))
                .thenReturn(pageOf(systemDiagnosis(4L)));

        service.history(7L, null, null);

        ArgumentCaptor<Pageable> pageable = ArgumentCaptor.forClass(Pageable.class);
        verify(repository).findVisibleByCreatorIdOrderByCreatedAtDesc(eq(7L), pageable.capture());
        assertEquals(0, pageable.getValue().getPageNumber());
        assertEquals(20, pageable.getValue().getPageSize());
    }

    private static DiagnosisResult systemDiagnosis(Long id) {
        DiagnosisResult d = new DiagnosisResult();
        d.setId(id);
        d.setAlertId(100L + id);
        d.setCreatorId(null);
        d.setSource("WEBHOOK");
        d.setStatus("SUCCESS");
        return d;
    }

    private static Page<DiagnosisResult> pageOf(DiagnosisResult d) {
        return new PageImpl<>(Collections.singletonList(d), PageRequest.of(0, 20), 1);
    }
}
