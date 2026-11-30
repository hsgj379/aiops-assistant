package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.HashUtils;
import com.aiops.assistant.common.NotFoundException;
import com.aiops.assistant.config.RagProperties;
import com.aiops.assistant.dto.KnowledgeChunkResponse;
import com.aiops.assistant.dto.KnowledgeIndexStatusResponse;
import com.aiops.assistant.entity.KnowledgeBase;
import com.aiops.assistant.entity.KnowledgeChunk;
import com.aiops.assistant.entity.KnowledgeIndexTask;
import com.aiops.assistant.repository.KnowledgeBaseRepository;
import com.aiops.assistant.repository.KnowledgeChunkRepository;
import com.aiops.assistant.repository.KnowledgeIndexTaskRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeIndexServiceImplTest {

    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock
    private KnowledgeChunkRepository chunkRepository;
    @Mock
    private KnowledgeIndexTaskRepository taskRepository;
    @Mock
    private KnowledgeIndexWorker worker;

    private KnowledgeIndexServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new KnowledgeIndexServiceImpl(knowledgeBaseRepository, chunkRepository,
                taskRepository, new RagProperties(), worker);
    }

    @AfterEach
    void clearTransactionSynchronization() {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.clearSynchronization();
        }
        TransactionSynchronizationManager.setActualTransactionActive(false);
    }

    @Test
    void reindexReturnsSuccessfulActiveRevisionWithoutCreatingDuplicateWork() {
        KnowledgeBase knowledgeBase = knowledgeBase(7L, "same");
        String hash = HashUtils.sha256("same");
        knowledgeBase.setContentHash(hash);
        knowledgeBase.setIndexedHash(hash);
        knowledgeBase.setActiveRevision(19L);
        knowledgeBase.setIndexStatus("INDEXED");
        KnowledgeIndexTask successful = task(19L, 7L, "SUCCESS", "COMPLETED", hash);
        when(knowledgeBaseRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(knowledgeBase));
        when(taskRepository.findByKnowledgeIdAndOperationAndStatusIn(
                eq(7L), eq("INDEX"), any())).thenReturn(Collections.emptyList());
        when(taskRepository.findFirstByKnowledgeIdAndOperationOrderByIdDesc(7L, "INDEX"))
                .thenReturn(Optional.of(successful));

        KnowledgeIndexStatusResponse response = service.reindex(7L, 3L);

        assertEquals(19L, response.getTaskId());
        assertEquals("SUCCESS", response.getStatus());
        assertEquals(19L, response.getActiveRevision());
        verify(taskRepository, never()).saveAndFlush(any());
        verify(worker, never()).processAsync(anyLong());
    }

    @Test
    void failedRetryTakesPriorityAndResetsAttemptsEvenWhenOldRevisionIsActive() {
        KnowledgeBase knowledgeBase = knowledgeBase(7L, "same");
        String hash = HashUtils.sha256("same");
        knowledgeBase.setContentHash(hash);
        knowledgeBase.setIndexedHash(hash);
        knowledgeBase.setActiveRevision(19L);
        KnowledgeIndexTask failed = task(21L, 7L, "FAILED", "EMBEDDING", hash);
        failed.setAttempts(3);
        failed.setErrorMessage("safe failure");
        when(knowledgeBaseRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(knowledgeBase));
        when(taskRepository.findByKnowledgeIdAndOperationAndStatusIn(
                eq(7L), eq("INDEX"), any())).thenReturn(Collections.emptyList());
        when(taskRepository.findFirstByKnowledgeIdAndOperationOrderByIdDesc(7L, "INDEX"))
                .thenReturn(Optional.of(failed));
        when(chunkRepository.countByKnowledgeIdAndRevision(7L, 21L)).thenReturn(0L);
        when(taskRepository.saveAndFlush(failed)).thenReturn(failed);

        KnowledgeIndexStatusResponse response = service.reindex(7L, 3L);

        assertEquals(21L, response.getTaskId());
        assertEquals("PENDING", response.getStatus());
        assertEquals(0, failed.getAttempts());
        assertEquals("CHUNKING", failed.getStage());
        assertNotNull(failed.getNextRetryAt());
        verify(worker).processAsync(21L);
    }

    @Test
    void cancellationAndNewTaskAreBothDispatchedOnlyAfterCommit() {
        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        KnowledgeBase knowledgeBase = knowledgeBase(7L, "new");
        KnowledgeIndexTask old = task(41L, 7L, "PENDING", "EMBEDDING", HashUtils.sha256("old"));
        when(taskRepository.findByKnowledgeIdAndOperationAndStatusIn(
                eq(7L), eq("INDEX"), any())).thenReturn(Collections.singletonList(old));
        when(taskRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            KnowledgeIndexTask task = invocation.getArgument(0);
            task.setId(42L);
            return task;
        });

        service.onDocumentSaved(knowledgeBase);

        assertEquals("CANCELLED", old.getStatus());
        verify(worker, never()).processAsync(anyLong());
        List<TransactionSynchronization> synchronizations = new ArrayList<TransactionSynchronization>(
                TransactionSynchronizationManager.getSynchronizations());
        for (TransactionSynchronization synchronization : synchronizations) {
            synchronization.afterCommit();
        }
        verify(worker).processAsync(41L);
        verify(worker).processAsync(42L);
    }

    @Test
    void zeroActiveRevisionDoesNotTrustIndexedHashAndCreatesRecoveryTask() {
        KnowledgeBase knowledgeBase = knowledgeBase(7L, "same");
        String hash = HashUtils.sha256("same");
        knowledgeBase.setIndexedHash(hash);
        knowledgeBase.setActiveRevision(0L);
        when(taskRepository.findByKnowledgeIdAndOperationAndStatusIn(
                eq(7L), eq("INDEX"), any())).thenReturn(Collections.emptyList());
        when(taskRepository.saveAndFlush(any())).thenAnswer(invocation -> {
            KnowledgeIndexTask task = invocation.getArgument(0);
            task.setId(50L);
            return task;
        });

        service.onDocumentSaved(knowledgeBase);

        assertEquals(hash, knowledgeBase.getContentHash());
        assertEquals("PENDING", knowledgeBase.getIndexStatus());
        verify(taskRepository).saveAndFlush(any());
        verify(worker).processAsync(50L);
    }

    @Test
    void chunksReadsOnlyActiveRevision() {
        KnowledgeBase knowledgeBase = knowledgeBase(7L, "body");
        knowledgeBase.setActiveRevision(9L);
        KnowledgeChunk active = new KnowledgeChunk();
        active.setId(90L);
        active.setKnowledgeId(7L);
        active.setRevision(9L);
        active.setChunkIndex(0);
        active.setContent("active chunk");
        active.setVectorId("4f2be18c-36ed-4b52-97f0-b2f5426b37f4");
        active.setVectorStatus("INDEXED");
        when(knowledgeBaseRepository.findByIdAndCreatorId(7L, 3L)).thenReturn(Optional.of(knowledgeBase));
        when(chunkRepository.findByKnowledgeIdAndRevisionOrderByChunkIndexAsc(7L, 9L))
                .thenReturn(Collections.singletonList(active));

        List<KnowledgeChunkResponse> result = service.chunks(7L, 3L);

        assertEquals(1, result.size());
        assertEquals(9L, result.get(0).getRevision());
        assertEquals("active chunk", result.get(0).getContent());
        verify(chunkRepository).findByKnowledgeIdAndRevisionOrderByChunkIndexAsc(7L, 9L);
    }

    @Test
    void statusRejectsMissingOrForeignKnowledgeBeforeReadingTasks() {
        when(knowledgeBaseRepository.findByIdAndCreatorId(7L, 3L)).thenReturn(Optional.empty());

        NotFoundException exception = assertThrows(NotFoundException.class,
                () -> service.status(7L, 3L));

        assertEquals("知识库不存在或无权限访问", exception.getMessage());
        verify(taskRepository, never()).findFirstByKnowledgeIdAndOperationOrderByIdDesc(anyLong(), anyString());
    }

    private KnowledgeBase knowledgeBase(Long id, String content) {
        KnowledgeBase knowledgeBase = new KnowledgeBase();
        knowledgeBase.setId(id);
        knowledgeBase.setCreatorId(3L);
        knowledgeBase.setContent(content);
        knowledgeBase.setActiveRevision(0L);
        knowledgeBase.setIndexStatus("PENDING");
        return knowledgeBase;
    }

    private KnowledgeIndexTask task(Long id, Long knowledgeId, String status,
                                    String stage, String contentHash) {
        KnowledgeIndexTask task = new KnowledgeIndexTask();
        task.setId(id);
        task.setKnowledgeId(knowledgeId);
        task.setOperation("INDEX");
        task.setStatus(status);
        task.setStage(stage);
        task.setContentHash(contentHash);
        task.setAttempts(0);
        task.setMaxAttempts(3);
        return task;
    }
}
