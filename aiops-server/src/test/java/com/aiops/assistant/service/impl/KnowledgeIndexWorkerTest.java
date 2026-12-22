package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.HashUtils;
import com.aiops.assistant.common.RagException;
import com.aiops.assistant.config.EmbeddingProperties;
import com.aiops.assistant.config.RagProperties;
import com.aiops.assistant.dto.ChunkData;
import com.aiops.assistant.dto.QdrantPoint;
import com.aiops.assistant.entity.KnowledgeBase;
import com.aiops.assistant.entity.KnowledgeChunk;
import com.aiops.assistant.entity.KnowledgeIndexTask;
import com.aiops.assistant.repository.KnowledgeBaseRepository;
import com.aiops.assistant.repository.KnowledgeChunkRepository;
import com.aiops.assistant.repository.KnowledgeIndexTaskRepository;
import com.aiops.assistant.service.EmbeddingService;
import com.aiops.assistant.service.MarkdownChunkingService;
import com.aiops.assistant.service.QdrantService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class KnowledgeIndexWorkerTest {

    @Mock
    private KnowledgeIndexTaskRepository taskRepository;
    @Mock
    private KnowledgeBaseRepository knowledgeBaseRepository;
    @Mock
    private KnowledgeChunkRepository chunkRepository;
    @Mock
    private MarkdownChunkingService chunkingService;
    @Mock
    private EmbeddingService embeddingService;
    @Mock
    private QdrantService qdrantService;

    private EmbeddingProperties embeddingProperties;
    private RagProperties ragProperties;
    private KnowledgeIndexWorker worker;

    @BeforeEach
    void setUp() {
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        TransactionStatus transactionStatus = mock(TransactionStatus.class);
        org.mockito.Mockito.lenient().when(transactionManager.getTransaction(any(TransactionDefinition.class))).thenReturn(transactionStatus);
        TransactionTemplate transactionTemplate = new TransactionTemplate(transactionManager);
        embeddingProperties = new EmbeddingProperties();
        embeddingProperties.setBatchSize(2);
        embeddingProperties.setModel("test-embedding");
        ragProperties = new RagProperties();
        ragProperties.setIndexRetryDelayMs(1000L);
        worker = new KnowledgeIndexWorker(taskRepository, knowledgeBaseRepository, chunkRepository,
                chunkingService, embeddingService, qdrantService,
                embeddingProperties, ragProperties, transactionTemplate);
    }

    @Test
    void constructingWorkerDoesNotMutateSharedTransactionTemplate() {
        PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
        TransactionTemplate shared = new TransactionTemplate(transactionManager);
        shared.setPropagationBehavior(TransactionDefinition.PROPAGATION_SUPPORTS);

        new KnowledgeIndexWorker(taskRepository, knowledgeBaseRepository, chunkRepository,
                chunkingService, embeddingService, qdrantService,
                embeddingProperties, ragProperties, shared);

        // Worker 内部需要 REQUIRES_NEW，但不得改到外部共享 Bean
        assertEquals(TransactionDefinition.PROPAGATION_SUPPORTS, shared.getPropagationBehavior());
    }

    @Test
    void cancellationAfterPartialUpsertDeletesOnlyItsOwnPointsAndRows() {
        String content = "new content";
        String hash = HashUtils.sha256(content);
        KnowledgeIndexTask task = task(41L, 7L, "INDEX", "PENDING", "CHUNKING");
        task.setContentHash(hash);
        KnowledgeBase knowledgeBase = knowledgeBase(7L, content);
        knowledgeBase.setContentHash(hash);
        knowledgeBase.setActiveRevision(7L);
        List<KnowledgeChunk> staged = new ArrayList<KnowledgeChunk>();
        when(taskRepository.findById(41L)).thenReturn(Optional.of(task));
        when(knowledgeBaseRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(knowledgeBase));
        when(chunkRepository.countByKnowledgeIdAndRevision(7L, 41L)).thenReturn(0L);
        when(chunkingService.chunk(content)).thenReturn(Collections.singletonList(
                new ChunkData("heading", "chunk body")));
        when(chunkRepository.saveAll(anyList())).thenAnswer(invocation -> {
            List<KnowledgeChunk> chunks = invocation.getArgument(0);
            for (KnowledgeChunk chunk : chunks) {
                if (chunk.getId() == null) {
                    chunk.setId(100L + chunk.getChunkIndex());
                }
                if (!staged.contains(chunk)) {
                    staged.add(chunk);
                }
            }
            return chunks;
        });
        when(chunkRepository.findByKnowledgeIdAndRevisionOrderByChunkIndexAsc(7L, 41L))
                .thenAnswer(invocation -> new ArrayList<KnowledgeChunk>(staged));
        when(embeddingService.embedBatch(Collections.singletonList("chunk body")))
                .thenReturn(Collections.singletonList(Arrays.asList(0.1D, 0.2D)));
        doAnswer(invocation -> {
            task.setStatus("CANCELLED");
            return null;
        }).when(qdrantService).upsertPoints(anyList());

        worker.process(41L);

        verify(qdrantService).upsertPoints(anyList());
        verify(qdrantService).deleteByKnowledgeIdAndRevision(7L, 41L);
        verify(chunkRepository).deleteByKnowledgeIdAndRevision(7L, 41L);
        verify(qdrantService, never()).deleteByKnowledgeIdAndRevisionLessThan(anyLong(), anyLong());
        verify(qdrantService, never()).deleteByKnowledgeId(anyLong());
        assertEquals("CANCELLED", task.getStatus());
        assertEquals("COMPLETED", task.getStage());
        assertEquals(7L, knowledgeBase.getActiveRevision());
    }

    @Test
    void cancelledActiveRevisionSwitchesToCleanupWithoutDeletingActiveRevision() {
        KnowledgeIndexTask task = task(41L, 7L, "INDEX", "CANCELLED", "CLEANUP");
        KnowledgeBase knowledgeBase = knowledgeBase(7L, "active content");
        knowledgeBase.setActiveRevision(41L);
        knowledgeBase.setIndexStatus("INDEXED");
        when(taskRepository.findById(41L)).thenReturn(Optional.of(task));
        when(knowledgeBaseRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(knowledgeBase));

        worker.process(41L);

        verify(qdrantService, never()).deleteByKnowledgeIdAndRevision(anyLong(), anyLong());
        verify(chunkRepository, never()).deleteByKnowledgeIdAndRevision(anyLong(), anyLong());
        verify(qdrantService).deleteByKnowledgeIdAndRevisionLessThan(7L, 41L);
        verify(chunkRepository).deleteByKnowledgeIdAndRevisionLessThan(7L, 41L);
        assertEquals("SUCCESS", task.getStatus());
        assertEquals("COMPLETED", task.getStage());
        assertEquals(41L, knowledgeBase.getActiveRevision());
        assertEquals("INDEXED", knowledgeBase.getIndexStatus());
    }

    @Test
    void ensuresCollectionBeforeChunkLimitFailureAndNeverCallsEmbedding() {
        String content = "body";
        String hash = HashUtils.sha256(content);
        KnowledgeIndexTask task = task(11L, 7L, "INDEX", "PENDING", "CHUNKING");
        task.setContentHash(hash);
        task.setMaxAttempts(1);
        KnowledgeBase knowledgeBase = knowledgeBase(7L, content);
        knowledgeBase.setContentHash(hash);
        ragProperties.setMaxChunksPerDocument(1);
        when(taskRepository.findById(11L)).thenReturn(Optional.of(task));
        when(knowledgeBaseRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(knowledgeBase));
        when(chunkRepository.countByKnowledgeIdAndRevision(7L, 11L)).thenReturn(0L);
        when(chunkingService.chunk(content)).thenReturn(Arrays.asList(
                new ChunkData("one", "first"), new ChunkData("two", "second")));

        worker.process(11L);

        InOrder order = inOrder(qdrantService, chunkingService);
        order.verify(qdrantService).ensureCollection();
        order.verify(chunkingService).chunk(content);
        verify(embeddingService, never()).embedBatch(anyList());
        verify(qdrantService, never()).upsertPoints(anyList());
        assertEquals("FAILED", task.getStatus());
        assertEquals("FAILED", knowledgeBase.getIndexStatus());
        assertTrue(task.getErrorMessage().contains("上限"));
    }

    @Test
    void emptyDocumentEnsuresCollectionAndActivatesWithoutEmbedding() {
        String content = "";
        String hash = HashUtils.sha256(content);
        KnowledgeIndexTask task = task(12L, 7L, "INDEX", "PENDING", "CHUNKING");
        task.setContentHash(hash);
        KnowledgeBase knowledgeBase = knowledgeBase(7L, content);
        knowledgeBase.setContentHash(hash);
        when(taskRepository.findById(12L)).thenReturn(Optional.of(task));
        when(knowledgeBaseRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(knowledgeBase));
        when(chunkRepository.countByKnowledgeIdAndRevision(7L, 12L)).thenReturn(0L);
        when(chunkingService.chunk(content)).thenReturn(Collections.emptyList());
        when(chunkRepository.findByKnowledgeIdAndRevisionOrderByChunkIndexAsc(7L, 12L))
                .thenReturn(Collections.emptyList());
        when(chunkRepository.findByKnowledgeIdOrderByChunkIndexAsc(7L))
                .thenReturn(Collections.emptyList());

        worker.process(12L);

        verify(qdrantService).ensureCollection();
        verify(embeddingService, never()).embedBatch(anyList());
        verify(qdrantService).deleteByKnowledgeIdAndRevisionLessThan(7L, 12L);
        assertEquals(12L, knowledgeBase.getActiveRevision());
        assertEquals(hash, knowledgeBase.getIndexedHash());
        assertEquals("INDEXED", knowledgeBase.getIndexStatus());
        assertEquals("SUCCESS", task.getStatus());
        assertEquals("COMPLETED", task.getStage());
    }

    @Test
    @SuppressWarnings("unchecked")
    void successfulBatchUsesDeterministicVectorIdAndMarksRowsAfterUpsert() {
        String content = "body";
        String hash = HashUtils.sha256(content);
        KnowledgeIndexTask task = task(31L, 7L, "INDEX", "PENDING", "CHUNKING");
        task.setContentHash(hash);
        KnowledgeBase knowledgeBase = knowledgeBase(7L, content);
        knowledgeBase.setContentHash(hash);
        List<KnowledgeChunk> staged = new ArrayList<KnowledgeChunk>();
        KnowledgeChunk newer = new KnowledgeChunk();
        newer.setRevision(32L);
        newer.setVectorStatus("INDEXED");
        when(taskRepository.findById(31L)).thenReturn(Optional.of(task));
        when(knowledgeBaseRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(knowledgeBase));
        when(chunkRepository.countByKnowledgeIdAndRevision(7L, 31L)).thenReturn(0L);
        when(chunkingService.chunk(content)).thenReturn(Collections.singletonList(
                new ChunkData("heading", "chunk body")));
        when(chunkRepository.saveAll(anyList())).thenAnswer(invocation -> {
            List<KnowledgeChunk> chunks = invocation.getArgument(0);
            for (KnowledgeChunk chunk : chunks) {
                if (chunk.getId() == null) {
                    chunk.setId(100L + chunk.getChunkIndex());
                }
                if (!staged.contains(chunk)) {
                    staged.add(chunk);
                }
            }
            return chunks;
        });
        when(chunkRepository.findByKnowledgeIdAndRevisionOrderByChunkIndexAsc(7L, 31L))
                .thenAnswer(invocation -> new ArrayList<KnowledgeChunk>(staged));
        when(chunkRepository.findByKnowledgeIdOrderByChunkIndexAsc(7L))
                .thenAnswer(invocation -> {
                    List<KnowledgeChunk> all = new ArrayList<KnowledgeChunk>(staged);
                    all.add(newer);
                    return all;
                });
        when(chunkRepository.findByIdIn(any())).thenAnswer(invocation -> new ArrayList<KnowledgeChunk>(staged));
        when(embeddingService.embedBatch(Collections.singletonList("chunk body")))
                .thenReturn(Collections.singletonList(Arrays.asList(0.1D, 0.2D)));

        worker.process(31L);

        ArgumentCaptor<List<QdrantPoint>> captor = ArgumentCaptor.forClass(List.class);
        verify(qdrantService).upsertPoints(captor.capture());
        QdrantPoint point = captor.getValue().get(0);
        String expectedId = UUID.nameUUIDFromBytes("7/31/0".getBytes(StandardCharsets.UTF_8)).toString();
        assertEquals(expectedId, point.getId());
        assertEquals(31L, point.getRevision());
        assertEquals(100L, point.getChunkId());
        assertEquals("INDEXED", staged.get(0).getVectorStatus());
        assertEquals("INDEXED", newer.getVectorStatus());
        verify(qdrantService).deleteByKnowledgeIdAndRevisionLessThan(7L, 31L);
        verify(chunkRepository).deleteByKnowledgeIdAndRevisionLessThan(7L, 31L);
        assertEquals("test-embedding", staged.get(0).getEmbeddingModel());
        assertNotNull(staged.get(0).getIndexedAt());
        assertEquals(31L, knowledgeBase.getActiveRevision());
        assertEquals("SUCCESS", task.getStatus());
    }

    @Test
    void cleanupFailureKeepsActiveIndexAvailableAndRetriesWithoutModelCalls() {
        KnowledgeIndexTask task = task(51L, 7L, "INDEX", "PENDING", "CLEANUP");
        task.setAttempts(1);
        KnowledgeBase knowledgeBase = knowledgeBase(7L, "active");
        knowledgeBase.setActiveRevision(51L);
        knowledgeBase.setIndexStatus("INDEXED");
        when(taskRepository.findById(51L)).thenReturn(Optional.of(task));
        when(knowledgeBaseRepository.findByIdForUpdate(7L)).thenReturn(Optional.of(knowledgeBase));
        doThrow(new RagException(503, "Qdrant 暂不可用"))
                .when(qdrantService).deleteByKnowledgeIdAndRevisionLessThan(7L, 51L);

        worker.process(51L);

        assertEquals("PENDING", task.getStatus());
        assertEquals("CLEANUP", task.getStage());
        assertEquals(1, task.getAttempts());
        assertNotNull(task.getNextRetryAt());
        assertEquals("INDEXED", knowledgeBase.getIndexStatus());
        verify(embeddingService, never()).embedBatch(anyList());
        verify(chunkRepository, never()).deleteByKnowledgeIdAndRevisionLessThan(anyLong(), anyLong());
    }

    @Test
    void deleteFailureAlwaysReturnsToPendingWithoutCallingModel() {
        KnowledgeIndexTask task = task(61L, 7L, "DELETE", "PENDING", "DELETING");
        task.setMaxAttempts(1);
        when(taskRepository.findById(61L)).thenReturn(Optional.of(task));
        doThrow(new RagException(503, "Qdrant 暂不可用"))
                .when(qdrantService).deleteByKnowledgeId(7L);

        worker.process(61L);

        assertEquals("PENDING", task.getStatus());
        assertEquals("DELETING", task.getStage());
        assertNotNull(task.getNextRetryAt());
        verify(embeddingService, never()).embedBatch(anyList());
    }

    private KnowledgeBase knowledgeBase(Long id, String content) {
        KnowledgeBase knowledgeBase = new KnowledgeBase();
        knowledgeBase.setId(id);
        knowledgeBase.setContent(content);
        knowledgeBase.setActiveRevision(0L);
        knowledgeBase.setIndexStatus("PENDING");
        return knowledgeBase;
    }

    private KnowledgeIndexTask task(Long id, Long knowledgeId, String operation,
                                    String status, String stage) {
        KnowledgeIndexTask task = new KnowledgeIndexTask();
        task.setId(id);
        task.setKnowledgeId(knowledgeId);
        task.setOperation(operation);
        task.setStatus(status);
        task.setStage(stage);
        task.setAttempts(0);
        task.setMaxAttempts(3);
        return task;
    }
}
