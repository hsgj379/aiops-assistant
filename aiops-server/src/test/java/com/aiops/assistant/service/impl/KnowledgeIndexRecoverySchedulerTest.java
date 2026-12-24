package com.aiops.assistant.service.impl;

import com.aiops.assistant.config.RagProperties;
import com.aiops.assistant.entity.KnowledgeIndexTask;
import com.aiops.assistant.repository.KnowledgeIndexTaskRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Collections;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 索引恢复调度：到期任务直接重排；超时 RUNNING 任务必须走条件更新，
 * 条件更新影响 0 行（说明状态已被并发改成终态）时不得再派发，避免"复活终态"。
 */
@ExtendWith(MockitoExtension.class)
class KnowledgeIndexRecoverySchedulerTest {

    @Mock
    private KnowledgeIndexTaskRepository taskRepository;
    @Mock
    private KnowledgeIndexWorker worker;
    @Mock
    private PlatformTransactionManager transactionManager;
    @Mock
    private TransactionStatus transactionStatus;

    private KnowledgeIndexRecoveryScheduler scheduler;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any(TransactionDefinition.class))).thenReturn(transactionStatus);
        RagProperties properties = new RagProperties();
        properties.setRecoveryStaleMs(1000L);
        scheduler = new KnowledgeIndexRecoveryScheduler(taskRepository, properties,
                new TransactionTemplate(transactionManager), worker);
    }

    @Test
    void dueAndStaleTasksAreSubmittedAfterStateTransactionCommits() {
        KnowledgeIndexTask due = task(1L, "PENDING");
        KnowledgeIndexTask stale = task(2L, "RUNNING");
        when(taskRepository.findTop20ByStatusAndNextRetryAtLessThanEqualOrderByIdAsc(
                any(String.class), any())).thenReturn(Collections.singletonList(due));
        when(taskRepository.findTop20ByStatusAndUpdatedAtBeforeOrderByIdAsc(
                any(String.class), any())).thenReturn(Collections.singletonList(stale));
        // 条件更新成功（任务仍是超时 RUNNING），本人才有权重排
        when(taskRepository.requeueStaleRunning(eq(2L), any(), any())).thenReturn(1);

        scheduler.recover();

        verify(taskRepository).requeueStaleRunning(eq(2L), any(), any());
        verify(taskRepository, never()).save(any(KnowledgeIndexTask.class));
        InOrder order = inOrder(transactionManager, worker);
        order.verify(transactionManager).commit(transactionStatus);
        order.verify(worker).processAsync(1L);
        order.verify(worker).processAsync(2L);
    }

    @Test
    void staleTaskWhoseStateChangedConcurrentlyIsNotRequeuedNorSubmitted() {
        KnowledgeIndexTask stale = task(2L, "RUNNING");
        when(taskRepository.findTop20ByStatusAndNextRetryAtLessThanEqualOrderByIdAsc(
                any(String.class), any())).thenReturn(Collections.<KnowledgeIndexTask>emptyList());
        when(taskRepository.findTop20ByStatusAndUpdatedAtBeforeOrderByIdAsc(
                any(String.class), any())).thenReturn(Collections.singletonList(stale));
        // Worker 已把任务写成 SUCCESS/FAILED：条件更新影响 0 行
        when(taskRepository.requeueStaleRunning(eq(2L), any(), any())).thenReturn(0);

        scheduler.recover();

        assertEquals("RUNNING", stale.getStatus());
        verify(taskRepository, never()).save(any(KnowledgeIndexTask.class));
        verify(worker, never()).processAsync(2L);
    }

    private KnowledgeIndexTask task(Long id, String status) {
        KnowledgeIndexTask task = new KnowledgeIndexTask();
        task.setId(id);
        task.setKnowledgeId(7L);
        task.setOperation("INDEX");
        task.setStatus(status);
        task.setStage("EMBEDDING");
        task.setAttempts(0);
        task.setMaxAttempts(3);
        return task;
    }
}
