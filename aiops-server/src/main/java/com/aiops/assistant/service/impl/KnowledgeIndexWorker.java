package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.AiException;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Component
public class KnowledgeIndexWorker {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexWorker.class);

    private static final String INDEX = "INDEX";
    private static final String DELETE = "DELETE";
    private static final String PENDING = "PENDING";
    private static final String RUNNING = "RUNNING";
    private static final String SUCCESS = "SUCCESS";
    private static final String FAILED = "FAILED";
    private static final String CANCELLED = "CANCELLED";
    private static final String CHUNKING = "CHUNKING";
    private static final String EMBEDDING = "EMBEDDING";
    private static final String UPSERTING = "UPSERTING";
    private static final String CLEANUP = "CLEANUP";
    private static final String DELETING = "DELETING";
    private static final String DISCARDING = "DISCARDING";
    private static final String COMPLETED = "COMPLETED";
    private static final String INDEXING = "INDEXING";
    private static final String INDEXED = "INDEXED";
    private static final int STRIPE_COUNT = 64;
    private static final Object[] STRIPES = new Object[STRIPE_COUNT];

    static {
        for (int i = 0; i < STRIPE_COUNT; i++) {
            STRIPES[i] = new Object();
        }
    }

    private final KnowledgeIndexTaskRepository taskRepository;
    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeChunkRepository chunkRepository;
    private final MarkdownChunkingService chunkingService;
    private final EmbeddingService embeddingService;
    private final QdrantService qdrantService;
    private final EmbeddingProperties embeddingProperties;
    private final RagProperties ragProperties;
    private final TransactionTemplate transactionTemplate;

    public KnowledgeIndexWorker(KnowledgeIndexTaskRepository taskRepository,
                                KnowledgeBaseRepository knowledgeBaseRepository,
                                KnowledgeChunkRepository chunkRepository,
                                MarkdownChunkingService chunkingService,
                                EmbeddingService embeddingService,
                                QdrantService qdrantService,
                                EmbeddingProperties embeddingProperties,
                                RagProperties ragProperties,
                                TransactionTemplate transactionTemplate) {
        this.taskRepository = taskRepository;
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.chunkRepository = chunkRepository;
        this.chunkingService = chunkingService;
        this.embeddingService = embeddingService;
        this.qdrantService = qdrantService;
        this.embeddingProperties = embeddingProperties;
        this.ragProperties = ragProperties;
        // 不能直接修改注入的 TransactionTemplate：Spring Boot 默认把它注册为单例 Bean，
        // 其他服务（如 DiagnosisServiceImpl）也会注入同一个实例；在此 setPropagationBehavior
        // 会把全局传播行为都改成 REQUIRES_NEW。这里复制一个 Worker 专用实例。
        TransactionTemplate workerTxTemplate = new TransactionTemplate(transactionTemplate.getTransactionManager());
        workerTxTemplate.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.transactionTemplate = workerTxTemplate;
    }

    public void process(Long id) {
        if (id == null) {
            return;
        }
        try {
            KnowledgeIndexTask brief = transactionTemplate.execute(
                    status -> taskRepository.findById(id).orElse(null));
            if (brief == null) {
                return;
            }
            synchronized (stripe(brief.getKnowledgeId())) {
                KnowledgeIndexTask current = transactionTemplate.execute(
                        status -> taskRepository.findById(id).orElse(null));
                if (current == null) {
                    return;
                }
                if (DELETE.equals(current.getOperation())) {
                    processDelete(id);
                } else if (INDEX.equals(current.getOperation())) {
                    processIndex(id, current.getKnowledgeId());
                }
            }
        } catch (RuntimeException ex) {
            log.warn("索引任务调度失败，taskId={}, error={}", id, safeError(ex));
        }
    }

    @Async("knowledgeIndexExecutor")
    public void processAsync(Long id) {
        process(id);
    }

    private Object stripe(Long knowledgeId) {
        long value = knowledgeId == null ? 0L : knowledgeId.longValue();
        int hash = (int) (value ^ (value >>> 32));
        return STRIPES[(hash & Integer.MAX_VALUE) % STRIPE_COUNT];
    }

    private void processIndex(Long taskId, Long knowledgeId) {
        try {
            KnowledgeIndexTask task = transactionTemplate.execute(
                    status -> taskRepository.findById(taskId).orElse(null));
            if (task == null) {
                return;
            }
            if (CANCELLED.equals(task.getStatus()) || DISCARDING.equals(task.getStage())) {
                discardCancelled(taskId, knowledgeId);
                return;
            }
            if (CLEANUP.equals(task.getStage())) {
                if (PENDING.equals(task.getStatus())) {
                    cleanup(taskId, knowledgeId);
                }
                return;
            }
            if (!PENDING.equals(task.getStatus()) || !isEmbeddingStage(task.getStage())) {
                return;
            }

            IndexSnapshot snapshot = claimAndSnapshot(taskId, knowledgeId);
            if (snapshot == null) {
                discardCancelled(taskId, knowledgeId);
                return;
            }

            // 必须在首次 Embedding 之前确认向量集合可用；空文档同样执行。
            qdrantService.ensureCollection();
            stageChunks(snapshot);

            while (true) {
                List<KnowledgeChunk> batch = nextBatch(snapshot);
                if (batch.isEmpty()) {
                    break;
                }
                List<String> texts = new ArrayList<String>(batch.size());
                for (KnowledgeChunk chunk : batch) {
                    texts.add(chunk.getContent());
                }

                List<List<Double>> vectors = embeddingService.embedBatch(texts);
                if (vectors == null || vectors.size() != batch.size()) {
                    throw new IndexProcessingException("向量服务返回数量与分块数量不一致");
                }
                markUpserting(snapshot);
                qdrantService.upsertPoints(toPoints(snapshot, batch, vectors));
                markBatchIndexed(snapshot, batch);
            }

            if (activate(snapshot)) {
                cleanup(taskId, knowledgeId);
            }
        } catch (TaskStoppedException ex) {
            // 已确认写入的批次保留状态；取消任务随后只清理自己的 revision。
            discardCancelled(taskId, knowledgeId);
        } catch (RuntimeException ex) {
            recordIndexFailure(taskId, knowledgeId, ex);
        }
    }

    private boolean isEmbeddingStage(String stage) {
        return CHUNKING.equals(stage) || EMBEDDING.equals(stage) || UPSERTING.equals(stage);
    }

    private IndexSnapshot claimAndSnapshot(Long taskId, Long knowledgeId) {
        return transactionTemplate.execute(status -> {
            KnowledgeBase knowledgeBase = knowledgeBaseRepository.findByIdForUpdate(knowledgeId).orElse(null);
            KnowledgeIndexTask task = taskRepository.findById(taskId).orElse(null);
            if (task == null || !PENDING.equals(task.getStatus())) {
                return null;
            }
            if (knowledgeBase == null) {
                cancel(task);
                taskRepository.save(task);
                return null;
            }

            String actualHash = HashUtils.sha256(knowledgeBase.getContent());
            if (!actualHash.equals(knowledgeBase.getContentHash())
                    || !actualHash.equals(task.getContentHash())) {
                cancel(task);
                taskRepository.save(task);
                return null;
            }

            task.setStatus(RUNNING);
            int claimedAttempts = (task.getAttempts() == null ? 0 : task.getAttempts()) + 1;
            task.setAttempts(claimedAttempts);
            task.setStartedAt(LocalDateTime.now());
            task.setEndedAt(null);
            task.setNextRetryAt(null);
            task.setErrorMessage(null);
            taskRepository.save(task);

            knowledgeBase.setIndexStatus(INDEXING);
            knowledgeBase.setIndexError(null);
            knowledgeBaseRepository.save(knowledgeBase);
            return new IndexSnapshot(task.getId(), task.getKnowledgeId(),
                    task.getContentHash(), knowledgeBase.getContent(), claimedAttempts);
        });
    }

    private void stageChunks(IndexSnapshot snapshot) {
        Boolean alreadyStaged = transactionTemplate.execute(status -> {
            KnowledgeIndexTask task = requireRunning(snapshot);
            long count = chunkRepository.countByKnowledgeIdAndRevision(
                    snapshot.knowledgeId, snapshot.taskId);
            if (!CHUNKING.equals(task.getStage()) || count > 0L) {
                if (CHUNKING.equals(task.getStage())) {
                    task.setStage(EMBEDDING);
                    taskRepository.save(task);
                }
                return Boolean.TRUE;
            }
            return Boolean.FALSE;
        });
        if (Boolean.TRUE.equals(alreadyStaged)) {
            return;
        }

        List<ChunkData> chunkData = chunkingService.chunk(snapshot.content);
        if (chunkData == null) {
            throw new IndexProcessingException("分块服务未返回有效结果");
        }
        int maxChunks = ragProperties.getMaxChunksPerDocument();
        if (chunkData.size() > maxChunks) {
            throw new IndexProcessingException("文档分块数量超过上限（最大 " + maxChunks + "）");
        }

        transactionTemplate.executeWithoutResult(status -> {
            KnowledgeIndexTask task = requireRunning(snapshot);
            if (!CHUNKING.equals(task.getStage())
                    || chunkRepository.countByKnowledgeIdAndRevision(
                    snapshot.knowledgeId, snapshot.taskId) > 0L) {
                return;
            }

            List<KnowledgeChunk> staged = new ArrayList<KnowledgeChunk>(chunkData.size());
            for (int i = 0; i < chunkData.size(); i++) {
                ChunkData data = chunkData.get(i);
                String content = data.getContent() == null ? "" : data.getContent();
                KnowledgeChunk chunk = new KnowledgeChunk();
                chunk.setKnowledgeId(snapshot.knowledgeId);
                chunk.setRevision(snapshot.taskId);
                chunk.setChunkIndex(i);
                chunk.setHeading(data.getHeading());
                chunk.setContent(content);
                chunk.setCharCount(content.length());
                chunk.setVectorId(deterministicVectorId(snapshot.knowledgeId, snapshot.taskId, i));
                chunk.setVectorStatus(PENDING);
                staged.add(chunk);
            }
            chunkRepository.saveAll(staged);
            chunkRepository.flush();
            task.setStage(EMBEDDING);
            taskRepository.save(task);
        });
    }

    private String deterministicVectorId(Long knowledgeId, Long revision, int chunkIndex) {
        String key = knowledgeId + "/" + revision + "/" + chunkIndex;
        return UUID.nameUUIDFromBytes(key.getBytes(StandardCharsets.UTF_8)).toString();
    }

    private List<KnowledgeChunk> nextBatch(IndexSnapshot snapshot) {
        List<KnowledgeChunk> result = transactionTemplate.execute(status -> {
            requireRunning(snapshot);
            List<KnowledgeChunk> chunks = chunkRepository
                    .findByKnowledgeIdAndRevisionOrderByChunkIndexAsc(
                            snapshot.knowledgeId, snapshot.taskId);
            int batchSize = Math.max(1, embeddingProperties.getBatchSize());
            List<KnowledgeChunk> pending = new ArrayList<KnowledgeChunk>(batchSize);
            for (KnowledgeChunk chunk : chunks) {
                if (!INDEXED.equals(chunk.getVectorStatus())) {
                    pending.add(chunk);
                    if (pending.size() == batchSize) {
                        break;
                    }
                }
            }
            return pending;
        });
        return result == null ? Collections.<KnowledgeChunk>emptyList() : result;
    }

    private void markUpserting(IndexSnapshot snapshot) {
        transactionTemplate.executeWithoutResult(status -> {
            KnowledgeIndexTask task = requireRunning(snapshot);
            task.setStage(UPSERTING);
            taskRepository.save(task);
        });
    }

    private List<QdrantPoint> toPoints(IndexSnapshot snapshot, List<KnowledgeChunk> batch,
                                       List<List<Double>> vectors) {
        List<QdrantPoint> points = new ArrayList<QdrantPoint>(batch.size());
        for (int i = 0; i < batch.size(); i++) {
            KnowledgeChunk chunk = batch.get(i);
            points.add(new QdrantPoint(chunk.getVectorId(), vectors.get(i),
                    snapshot.knowledgeId, chunk.getId(), snapshot.taskId,
                    chunk.getChunkIndex(), chunk.getHeading()));
        }
        return points;
    }

    private void markBatchIndexed(IndexSnapshot snapshot, List<KnowledgeChunk> batch) {
        transactionTemplate.executeWithoutResult(status -> {
            requireRunning(snapshot);
            List<Long> ids = new ArrayList<Long>(batch.size());
            for (KnowledgeChunk chunk : batch) {
                ids.add(chunk.getId());
            }
            List<KnowledgeChunk> persisted = chunkRepository.findByIdIn(ids);
            Map<Long, KnowledgeChunk> byId = new HashMap<Long, KnowledgeChunk>();
            for (KnowledgeChunk chunk : persisted) {
                byId.put(chunk.getId(), chunk);
            }

            LocalDateTime now = LocalDateTime.now();
            List<KnowledgeChunk> updated = new ArrayList<KnowledgeChunk>(batch.size());
            for (KnowledgeChunk source : batch) {
                KnowledgeChunk chunk = byId.get(source.getId());
                if (chunk != null && snapshot.taskId.equals(chunk.getRevision())) {
                    chunk.setVectorStatus(INDEXED);
                    chunk.setEmbeddingModel(embeddingProperties.getModel());
                    chunk.setIndexedAt(now);
                    chunk.setLastError(null);
                    updated.add(chunk);
                }
            }
            chunkRepository.saveAll(updated);

            KnowledgeIndexTask task = taskRepository.findById(snapshot.taskId).orElse(null);
            if (task != null && RUNNING.equals(task.getStatus())) {
                task.setStage(EMBEDDING);
                taskRepository.save(task);
            }
        });
    }

    private boolean activate(IndexSnapshot snapshot) {
        Boolean activated = transactionTemplate.execute(status -> {
            KnowledgeIndexTask task = requireRunning(snapshot);
            List<KnowledgeChunk> current = chunkRepository
                    .findByKnowledgeIdAndRevisionOrderByChunkIndexAsc(
                            snapshot.knowledgeId, snapshot.taskId);
            for (KnowledgeChunk chunk : current) {
                if (!INDEXED.equals(chunk.getVectorStatus())) {
                    throw new IndexProcessingException("仍有分块未完成向量写入");
                }
            }

            KnowledgeBase knowledgeBase = knowledgeBaseRepository.findByIdForUpdate(snapshot.knowledgeId)
                    .orElseThrow(TaskStoppedException::new);
            List<KnowledgeChunk> allChunks = chunkRepository
                    .findByKnowledgeIdOrderByChunkIndexAsc(snapshot.knowledgeId);
            List<KnowledgeChunk> oldChunks = new ArrayList<KnowledgeChunk>();
            for (KnowledgeChunk chunk : allChunks) {
                if (chunk.getRevision() < snapshot.taskId) {
                    chunk.setVectorStatus(DELETING);
                    oldChunks.add(chunk);
                }
            }
            chunkRepository.saveAll(oldChunks);

            LocalDateTime now = LocalDateTime.now();
            knowledgeBase.setActiveRevision(snapshot.taskId);
            knowledgeBase.setIndexedHash(snapshot.contentHash);
            knowledgeBase.setIndexStatus(INDEXED);
            knowledgeBase.setIndexError(null);
            knowledgeBase.setIndexedAt(now);
            knowledgeBaseRepository.save(knowledgeBase);

            task.setStage(CLEANUP);
            task.setStatus(PENDING);
            task.setNextRetryAt(now);
            task.setErrorMessage(null);
            taskRepository.save(task);
            return Boolean.TRUE;
        });
        return Boolean.TRUE.equals(activated);
    }

    private KnowledgeIndexTask requireRunning(IndexSnapshot snapshot) {
        KnowledgeBase knowledgeBase = knowledgeBaseRepository.findByIdForUpdate(snapshot.knowledgeId).orElse(null);
        KnowledgeIndexTask task = taskRepository.findById(snapshot.taskId).orElse(null);
        if (task == null || !RUNNING.equals(task.getStatus())) {
            throw new TaskStoppedException();
        }
        // attempts 是领取时写入的 fencing token（第 N 次执行）：被"超时恢复 + 重新领取"后，
        // 新 Worker 会把它 +1，旧 Worker 之后的所有写入都会因此失效，不会覆盖新执行的结果。
        if (task.getAttempts() == null || task.getAttempts().intValue() != snapshot.attempts) {
            throw new TaskStoppedException();
        }
        String actualHash = knowledgeBase == null ? null : HashUtils.sha256(knowledgeBase.getContent());
        if (knowledgeBase == null || !snapshot.contentHash.equals(knowledgeBase.getContentHash())
                || !snapshot.contentHash.equals(actualHash)) {
            throw new TaskStoppedException();
        }
        return task;
    }

    private void cleanup(Long taskId, Long knowledgeId) {
        CleanupSnapshot snapshot;
        try {
            snapshot = claimCleanup(taskId, knowledgeId);
            if (snapshot == null) {
                return;
            }
            // revision 是数据库自增任务 ID；只清理严格更旧的版本，绝不触碰新 active/staged。
            qdrantService.deleteByKnowledgeIdAndRevisionLessThan(snapshot.knowledgeId, snapshot.taskId);
            transactionTemplate.executeWithoutResult(status -> {
                KnowledgeBase knowledgeBase = knowledgeBaseRepository.findByIdForUpdate(knowledgeId).orElse(null);
                KnowledgeIndexTask task = taskRepository.findById(taskId).orElse(null);
                if (task == null || !RUNNING.equals(task.getStatus()) || !CLEANUP.equals(task.getStage())) {
                    return;
                }
                if (knowledgeBase == null || !taskId.equals(knowledgeBase.getActiveRevision())) {
                    complete(task);
                    taskRepository.save(task);
                    return;
                }
                chunkRepository.deleteByKnowledgeIdAndRevisionLessThan(knowledgeId, taskId);
                complete(task);
                taskRepository.save(task);
                knowledgeBase.setIndexStatus(INDEXED);
                knowledgeBase.setIndexError(null);
                knowledgeBaseRepository.save(knowledgeBase);
            });
        } catch (RuntimeException ex) {
            recordCleanupFailure(taskId, knowledgeId, ex);
        }
    }

    private CleanupSnapshot claimCleanup(Long taskId, Long knowledgeId) {
        return transactionTemplate.execute(status -> {
            KnowledgeBase knowledgeBase = knowledgeBaseRepository.findByIdForUpdate(knowledgeId).orElse(null);
            KnowledgeIndexTask task = taskRepository.findById(taskId).orElse(null);
            if (task == null || !PENDING.equals(task.getStatus()) || !CLEANUP.equals(task.getStage())) {
                return null;
            }
            if (knowledgeBase == null || !taskId.equals(knowledgeBase.getActiveRevision())) {
                complete(task);
                taskRepository.save(task);
                return null;
            }
            task.setStatus(RUNNING);
            task.setStartedAt(LocalDateTime.now());
            task.setEndedAt(null);
            task.setNextRetryAt(null);
            task.setErrorMessage(null);
            taskRepository.save(task);
            return new CleanupSnapshot(task.getId(), knowledgeId);
        });
    }

    private void discardCancelled(Long taskId, Long knowledgeId) {
        try {
            DiscardSnapshot snapshot = claimDiscard(taskId, knowledgeId);
            if (snapshot == null) {
                return;
            }
            if (snapshot.active) {
                cleanup(taskId, knowledgeId);
                return;
            }

            qdrantService.deleteByKnowledgeIdAndRevision(knowledgeId, taskId);
            Boolean needsCleanup = transactionTemplate.execute(status -> {
                KnowledgeBase knowledgeBase = knowledgeBaseRepository.findByIdForUpdate(knowledgeId).orElse(null);
                KnowledgeIndexTask task = taskRepository.findById(taskId).orElse(null);
                if (task == null || !RUNNING.equals(task.getStatus()) || !DISCARDING.equals(task.getStage())) {
                    return Boolean.FALSE;
                }
                if (knowledgeBase != null && taskId.equals(knowledgeBase.getActiveRevision())) {
                    task.setStatus(PENDING);
                    task.setStage(CLEANUP);
                    task.setNextRetryAt(LocalDateTime.now());
                    taskRepository.save(task);
                    return Boolean.TRUE;
                }

                chunkRepository.deleteByKnowledgeIdAndRevision(knowledgeId, taskId);
                task.setStatus(CANCELLED);
                task.setStage(COMPLETED);
                task.setNextRetryAt(null);
                task.setEndedAt(LocalDateTime.now());
                task.setErrorMessage(null);
                taskRepository.save(task);
                return Boolean.FALSE;
            });
            if (Boolean.TRUE.equals(needsCleanup)) {
                cleanup(taskId, knowledgeId);
            }
        } catch (RuntimeException ex) {
            recordDiscardFailure(taskId, knowledgeId, ex);
        }
    }

    private DiscardSnapshot claimDiscard(Long taskId, Long knowledgeId) {
        return transactionTemplate.execute(status -> {
            KnowledgeBase knowledgeBase = knowledgeBaseRepository.findByIdForUpdate(knowledgeId).orElse(null);
            KnowledgeIndexTask task = taskRepository.findById(taskId).orElse(null);
            if (task == null || COMPLETED.equals(task.getStage())) {
                return null;
            }
            boolean cancelled = CANCELLED.equals(task.getStatus());
            boolean retry = PENDING.equals(task.getStatus()) && DISCARDING.equals(task.getStage());
            if (!cancelled && !retry) {
                return null;
            }

            boolean active = knowledgeBase != null && taskId.equals(knowledgeBase.getActiveRevision());
            if (active) {
                task.setStatus(PENDING);
                task.setStage(CLEANUP);
                task.setNextRetryAt(LocalDateTime.now());
                task.setErrorMessage(null);
            } else {
                task.setStatus(RUNNING);
                task.setStage(DISCARDING);
                task.setStartedAt(LocalDateTime.now());
                task.setEndedAt(null);
                task.setNextRetryAt(null);
                task.setErrorMessage(null);
            }
            taskRepository.save(task);
            return new DiscardSnapshot(task.getId(), knowledgeId, active);
        });
    }

    private void recordDiscardFailure(Long taskId, Long knowledgeId, RuntimeException failure) {
        String safeMessage = safeError(failure);
        try {
            transactionTemplate.executeWithoutResult(status -> {
                KnowledgeBase knowledgeBase = knowledgeBaseRepository.findByIdForUpdate(knowledgeId).orElse(null);
                KnowledgeIndexTask task = taskRepository.findById(taskId).orElse(null);
                if (task == null || !RUNNING.equals(task.getStatus()) || !DISCARDING.equals(task.getStage())) {
                    return;
                }
                boolean active = knowledgeBase != null && taskId.equals(knowledgeBase.getActiveRevision());
                task.setStatus(PENDING);
                task.setStage(active ? CLEANUP : DISCARDING);
                task.setNextRetryAt(retryTime());
                task.setEndedAt(null);
                task.setErrorMessage(safeMessage);
                taskRepository.save(task);
            });
            log.warn("取消修订清理失败，taskId={}, stage=DISCARDING, error={}", taskId, safeMessage);
        } catch (RuntimeException recordingFailure) {
            log.warn("取消修订失败状态记录失败，taskId={}, errorType={}",
                    taskId, recordingFailure.getClass().getSimpleName());
        }
    }

    private void processDelete(Long taskId) {
        Long knowledgeId;
        try {
            knowledgeId = transactionTemplate.execute(status -> {
                KnowledgeIndexTask task = taskRepository.findById(taskId).orElse(null);
                if (task == null || !PENDING.equals(task.getStatus())) {
                    return null;
                }
                task.setStatus(RUNNING);
                task.setStage(DELETING);
                task.setAttempts((task.getAttempts() == null ? 0 : task.getAttempts()) + 1);
                task.setStartedAt(LocalDateTime.now());
                task.setEndedAt(null);
                task.setNextRetryAt(null);
                task.setErrorMessage(null);
                taskRepository.save(task);
                return task.getKnowledgeId();
            });
            if (knowledgeId == null) {
                return;
            }
            qdrantService.deleteByKnowledgeId(knowledgeId);
            transactionTemplate.executeWithoutResult(status -> {
                KnowledgeIndexTask task = taskRepository.findById(taskId).orElse(null);
                if (task != null && RUNNING.equals(task.getStatus())) {
                    complete(task);
                    taskRepository.save(task);
                }
            });
        } catch (RuntimeException ex) {
            recordDeleteFailure(taskId, ex);
        }
    }

    private void complete(KnowledgeIndexTask task) {
        task.setStatus(SUCCESS);
        task.setStage(COMPLETED);
        task.setNextRetryAt(null);
        task.setEndedAt(LocalDateTime.now());
        task.setErrorMessage(null);
    }

    private void cancel(KnowledgeIndexTask task) {
        task.setStatus(CANCELLED);
        task.setNextRetryAt(null);
        task.setEndedAt(LocalDateTime.now());
    }

    private void recordIndexFailure(Long taskId, Long knowledgeId, RuntimeException failure) {
        String safeMessage = safeError(failure);
        try {
            transactionTemplate.executeWithoutResult(status -> {
                KnowledgeBase knowledgeBase = knowledgeBaseRepository.findByIdForUpdate(knowledgeId).orElse(null);
                KnowledgeIndexTask task = taskRepository.findById(taskId).orElse(null);
                if (knowledgeBase == null || task == null || !RUNNING.equals(task.getStatus())) {
                    return;
                }
                if (CLEANUP.equals(task.getStage())) {
                    setCleanupRetry(task, safeMessage);
                    taskRepository.save(task);
                    return;
                }

                List<KnowledgeChunk> chunks = chunkRepository
                        .findByKnowledgeIdAndRevisionOrderByChunkIndexAsc(
                                task.getKnowledgeId(), task.getId());
                List<KnowledgeChunk> failedChunks = new ArrayList<KnowledgeChunk>();
                for (KnowledgeChunk chunk : chunks) {
                    if (!INDEXED.equals(chunk.getVectorStatus())) {
                        chunk.setVectorStatus(FAILED);
                        chunk.setLastError(safeMessage);
                        failedChunks.add(chunk);
                    }
                }
                chunkRepository.saveAll(failedChunks);

                int attempts = task.getAttempts() == null ? 0 : task.getAttempts();
                int maxAttempts = task.getMaxAttempts() == null
                        ? ragProperties.getIndexMaxAttempts() : task.getMaxAttempts();
                task.setErrorMessage(safeMessage);
                if (attempts < maxAttempts) {
                    task.setStatus(PENDING);
                    task.setNextRetryAt(retryTime());
                    task.setEndedAt(null);
                } else {
                    task.setStatus(FAILED);
                    task.setNextRetryAt(null);
                    task.setEndedAt(LocalDateTime.now());
                }
                taskRepository.save(task);

                if (task.getContentHash().equals(knowledgeBase.getContentHash())) {
                    knowledgeBase.setIndexStatus(task.getStatus());
                    knowledgeBase.setIndexError(safeMessage);
                    knowledgeBaseRepository.save(knowledgeBase);
                }
            });
            log.warn("索引任务处理失败，taskId={}, error={}", taskId, safeMessage);
        } catch (RuntimeException recordingFailure) {
            log.warn("索引任务失败状态记录失败，taskId={}, errorType={}",
                    taskId, recordingFailure.getClass().getSimpleName());
        }
    }

    private void recordCleanupFailure(Long taskId, Long knowledgeId, RuntimeException failure) {
        String safeMessage = safeError(failure);
        try {
            transactionTemplate.executeWithoutResult(status -> {
                KnowledgeBase knowledgeBase = knowledgeBaseRepository.findByIdForUpdate(knowledgeId).orElse(null);
                KnowledgeIndexTask task = taskRepository.findById(taskId).orElse(null);
                if (task == null || !RUNNING.equals(task.getStatus()) || !CLEANUP.equals(task.getStage())) {
                    return;
                }
                setCleanupRetry(task, safeMessage);
                taskRepository.save(task);
                if (knowledgeBase != null && taskId.equals(knowledgeBase.getActiveRevision())) {
                    knowledgeBase.setIndexStatus(INDEXED);
                    knowledgeBase.setIndexError(null);
                    knowledgeBaseRepository.save(knowledgeBase);
                }
            });
            log.warn("索引清理任务处理失败，taskId={}, stage=CLEANUP, error={}", taskId, safeMessage);
        } catch (RuntimeException recordingFailure) {
            log.warn("索引清理失败状态记录失败，taskId={}, errorType={}",
                    taskId, recordingFailure.getClass().getSimpleName());
        }
    }

    private void setCleanupRetry(KnowledgeIndexTask task, String safeMessage) {
        task.setStatus(PENDING);
        task.setStage(CLEANUP);
        task.setNextRetryAt(retryTime());
        task.setEndedAt(null);
        task.setErrorMessage(safeMessage);
    }

    private void recordDeleteFailure(Long taskId, RuntimeException failure) {
        String safeMessage = safeError(failure);
        try {
            transactionTemplate.executeWithoutResult(status -> {
                KnowledgeIndexTask task = taskRepository.findById(taskId).orElse(null);
                if (task == null || !RUNNING.equals(task.getStatus())) {
                    return;
                }
                task.setStatus(PENDING);
                task.setStage(DELETING);
                task.setNextRetryAt(retryTime());
                task.setEndedAt(null);
                task.setErrorMessage(safeMessage);
                taskRepository.save(task);
            });
            log.warn("向量删除任务处理失败，taskId={}, error={}", taskId, safeMessage);
        } catch (RuntimeException recordingFailure) {
            log.warn("向量删除失败状态记录失败，taskId={}, errorType={}",
                    taskId, recordingFailure.getClass().getSimpleName());
        }
    }

    private LocalDateTime retryTime() {
        return LocalDateTime.now().plusNanos(Math.max(0L, ragProperties.getIndexRetryDelayMs()) * 1000000L);
    }

    private String safeError(Throwable failure) {
        String detail = "索引处理失败";
        if (failure instanceof IndexProcessingException
                || failure instanceof RagException || failure instanceof AiException) {
            detail = failure.getMessage() == null ? detail : failure.getMessage();
        }
        String value = failure.getClass().getSimpleName() + ": " + detail;
        return value.length() <= 512 ? value : value.substring(0, 512);
    }

    private static class DiscardSnapshot {
        private final Long taskId;
        private final Long knowledgeId;
        private final boolean active;

        private DiscardSnapshot(Long taskId, Long knowledgeId, boolean active) {
            this.taskId = taskId;
            this.knowledgeId = knowledgeId;
            this.active = active;
        }
    }

    private static class IndexSnapshot {
        private final Long taskId;
        private final Long knowledgeId;
        private final String contentHash;
        private final String content;
        /** 本次领取时的 attempts（第 N 次执行），作为 fencing token 使用。 */
        private final int attempts;

        private IndexSnapshot(Long taskId, Long knowledgeId, String contentHash, String content,
                              int attempts) {
            this.taskId = taskId;
            this.knowledgeId = knowledgeId;
            this.contentHash = contentHash;
            this.content = content;
            this.attempts = attempts;
        }
    }

    private static class CleanupSnapshot {
        private final Long taskId;
        private final Long knowledgeId;

        private CleanupSnapshot(Long taskId, Long knowledgeId) {
            this.taskId = taskId;
            this.knowledgeId = knowledgeId;
        }
    }

    private static class IndexProcessingException extends RuntimeException {
        private static final long serialVersionUID = 1L;

        private IndexProcessingException(String message) {
            super(message);
        }
    }

    private static class TaskStoppedException extends RuntimeException {
        private static final long serialVersionUID = 1L;
    }
}
