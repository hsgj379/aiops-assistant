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
import com.aiops.assistant.service.KnowledgeIndexService;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationAdapter;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@Service
public class KnowledgeIndexServiceImpl implements KnowledgeIndexService {

    static final String INDEX = "INDEX";
    static final String DELETE = "DELETE";
    static final String PENDING = "PENDING";
    static final String RUNNING = "RUNNING";
    static final String SUCCESS = "SUCCESS";
    static final String FAILED = "FAILED";
    static final String CANCELLED = "CANCELLED";
    static final String CHUNKING = "CHUNKING";
    static final String EMBEDDING = "EMBEDDING";
    static final String CLEANUP = "CLEANUP";
    static final String DELETING = "DELETING";
    static final String INDEXING = "INDEXING";
    static final String INDEXED = "INDEXED";
    private static final String NOT_FOUND_MESSAGE = "知识库不存在或无权限访问";
    private static final List<String> ACTIVE_STATUSES = Arrays.asList(PENDING, RUNNING);

    private final KnowledgeBaseRepository knowledgeBaseRepository;
    private final KnowledgeChunkRepository knowledgeChunkRepository;
    private final KnowledgeIndexTaskRepository taskRepository;
    private final RagProperties ragProperties;
    private final KnowledgeIndexWorker worker;

    public KnowledgeIndexServiceImpl(KnowledgeBaseRepository knowledgeBaseRepository,
                                     KnowledgeChunkRepository knowledgeChunkRepository,
                                     KnowledgeIndexTaskRepository taskRepository,
                                     RagProperties ragProperties,
                                     KnowledgeIndexWorker worker) {
        this.knowledgeBaseRepository = knowledgeBaseRepository;
        this.knowledgeChunkRepository = knowledgeChunkRepository;
        this.taskRepository = taskRepository;
        this.ragProperties = ragProperties;
        this.worker = worker;
    }

    @Override
    @Transactional
    public void onDocumentSaved(KnowledgeBase entity) {
        String contentHash = HashUtils.sha256(entity.getContent());
        entity.setContentHash(contentHash);

        List<KnowledgeIndexTask> activeTasks = activeTasks(entity.getId(), INDEX);
        if (entity.getActiveRevision() != null && entity.getActiveRevision() > 0L
                && contentHash.equals(entity.getIndexedHash())) {
            cancelAll(activeTasks);
            entity.setIndexStatus(INDEXED);
            entity.setIndexError(null);
            return;
        }

        KnowledgeIndexTask existing = retainMatchingTask(activeTasks, contentHash);
        if (existing != null) {
            entity.setIndexStatus(RUNNING.equals(existing.getStatus()) ? INDEXING : PENDING);
            entity.setIndexError(null);
            dispatchAfterCommit(existing.getId());
            return;
        }

        KnowledgeIndexTask task = newTask(entity.getId(), INDEX, contentHash, CHUNKING);
        entity.setIndexStatus(PENDING);
        entity.setIndexError(null);
        dispatchAfterCommit(task.getId());
    }

    @Override
    @Transactional
    public KnowledgeIndexStatusResponse reindex(Long id, Long userId) {
        KnowledgeBase entity = requireOwnedForUpdate(id, userId);
        String contentHash = HashUtils.sha256(entity.getContent());
        entity.setContentHash(contentHash);

        List<KnowledgeIndexTask> activeTasks = activeTasks(id, INDEX);
        KnowledgeIndexTask existing = retainMatchingTask(activeTasks, contentHash);
        if (existing != null) {
            entity.setIndexStatus(RUNNING.equals(existing.getStatus()) ? INDEXING : PENDING);
            entity.setIndexError(null);
            dispatchAfterCommit(existing.getId());
            return toStatusResponse(existing, entity);
        }

        KnowledgeIndexTask latest = taskRepository
                .findFirstByKnowledgeIdAndOperationOrderByIdDesc(id, INDEX).orElse(null);
        KnowledgeIndexTask task;
        if (latest != null && FAILED.equals(latest.getStatus())
                && contentHash.equals(latest.getContentHash())
                && !CLEANUP.equals(latest.getStage())) {
            task = latest;
            task.setStatus(PENDING);
            task.setStage(knowledgeChunkRepository.countByKnowledgeIdAndRevision(id, task.getId()) > 0L
                    ? EMBEDDING : CHUNKING);
            task.setAttempts(0);
            task.setMaxAttempts(ragProperties.getIndexMaxAttempts());
            task.setErrorMessage(null);
            task.setNextRetryAt(LocalDateTime.now());
            task.setStartedAt(null);
            task.setEndedAt(null);
            taskRepository.saveAndFlush(task);
        } else if (entity.getActiveRevision() != null && entity.getActiveRevision() > 0L
                && contentHash.equals(entity.getIndexedHash())
                && latest != null && SUCCESS.equals(latest.getStatus())
                && entity.getActiveRevision().equals(latest.getId())) {
            entity.setIndexStatus(INDEXED);
            entity.setIndexError(null);
            return toStatusResponse(latest, entity);
        } else {
            task = newTask(id, INDEX, contentHash, CHUNKING);
        }

        entity.setIndexStatus(PENDING);
        entity.setIndexError(null);
        dispatchAfterCommit(task.getId());
        return toStatusResponse(task, entity);
    }

    @Override
    @Transactional(readOnly = true)
    public KnowledgeIndexStatusResponse status(Long id, Long userId) {
        KnowledgeBase entity = requireOwned(id, userId);
        KnowledgeIndexTask latest = taskRepository
                .findFirstByKnowledgeIdAndOperationOrderByIdDesc(id, INDEX).orElse(null);
        return toStatusResponse(latest, entity);
    }

    @Override
    @Transactional(readOnly = true)
    public List<KnowledgeChunkResponse> chunks(Long id, Long userId) {
        KnowledgeBase entity = requireOwned(id, userId);
        Long activeRevision = entity.getActiveRevision();
        if (activeRevision == null || activeRevision <= 0L) {
            return Collections.emptyList();
        }

        List<KnowledgeChunk> chunks = knowledgeChunkRepository
                .findByKnowledgeIdAndRevisionOrderByChunkIndexAsc(id, activeRevision);
        List<KnowledgeChunkResponse> responses = new ArrayList<KnowledgeChunkResponse>(chunks.size());
        for (KnowledgeChunk chunk : chunks) {
            responses.add(toChunkResponse(chunk));
        }
        return responses;
    }

    @Override
    @Transactional
    public void enqueueDeletion(KnowledgeBase entity) {
        cancelAll(activeTasks(entity.getId(), INDEX));
        entity.setIndexStatus(DELETING);
        entity.setIndexError(null);

        KnowledgeIndexTask existing = retainMatchingTask(activeTasks(entity.getId(), DELETE), null);
        KnowledgeIndexTask task = existing;
        if (task == null) {
            task = newTask(entity.getId(), DELETE, entity.getContentHash(), DELETING);
        }
        dispatchAfterCommit(task.getId());
    }

    private KnowledgeIndexTask newTask(Long knowledgeId, String operation,
                                       String contentHash, String stage) {
        KnowledgeIndexTask task = new KnowledgeIndexTask();
        task.setKnowledgeId(knowledgeId);
        task.setOperation(operation);
        task.setStatus(PENDING);
        task.setStage(stage);
        task.setContentHash(contentHash);
        task.setAttempts(0);
        task.setMaxAttempts(ragProperties.getIndexMaxAttempts());
        task.setNextRetryAt(LocalDateTime.now());
        return taskRepository.saveAndFlush(task);
    }

    private List<KnowledgeIndexTask> activeTasks(Long knowledgeId, String operation) {
        return taskRepository.findByKnowledgeIdAndOperationAndStatusIn(
                knowledgeId, operation, ACTIVE_STATUSES);
    }

    private KnowledgeIndexTask retainMatchingTask(List<KnowledgeIndexTask> tasks, String contentHash) {
        KnowledgeIndexTask retained = null;
        for (KnowledgeIndexTask task : tasks) {
            if (contentHash != null && !contentHash.equals(task.getContentHash())) {
                continue;
            }
            if (retained == null || compareIds(task, retained) > 0) {
                retained = task;
            }
        }
        if (retained == null) {
            cancelAll(tasks);
            return null;
        }

        List<KnowledgeIndexTask> cancelled = new ArrayList<KnowledgeIndexTask>();
        for (KnowledgeIndexTask task : tasks) {
            if (task != retained) {
                cancel(task);
                cancelled.add(task);
            }
        }
        if (!cancelled.isEmpty()) {
            taskRepository.saveAll(cancelled);
        }
        return retained;
    }

    private int compareIds(KnowledgeIndexTask left, KnowledgeIndexTask right) {
        if (left.getId() == null) {
            return right.getId() == null ? 0 : -1;
        }
        if (right.getId() == null) {
            return 1;
        }
        return left.getId().compareTo(right.getId());
    }

    private void cancelAll(List<KnowledgeIndexTask> tasks) {
        if (tasks.isEmpty()) {
            return;
        }
        for (KnowledgeIndexTask task : tasks) {
            cancel(task);
        }
        taskRepository.saveAll(tasks);
    }

    private void cancel(KnowledgeIndexTask task) {
        task.setStatus(CANCELLED);
        task.setNextRetryAt(null);
        task.setEndedAt(LocalDateTime.now());
        dispatchAfterCommit(task.getId());
    }

    private KnowledgeBase requireOwned(Long id, Long userId) {
        return knowledgeBaseRepository.findByIdAndCreatorId(id, userId)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND_MESSAGE));
    }

    private KnowledgeBase requireOwnedForUpdate(Long id, Long userId) {
        KnowledgeBase entity = knowledgeBaseRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new NotFoundException(NOT_FOUND_MESSAGE));
        if (!userId.equals(entity.getCreatorId())) {
            throw new NotFoundException(NOT_FOUND_MESSAGE);
        }
        return entity;
    }

    private KnowledgeIndexStatusResponse toStatusResponse(KnowledgeIndexTask task, KnowledgeBase entity) {
        KnowledgeIndexStatusResponse response = new KnowledgeIndexStatusResponse();
        response.setKnowledgeId(entity.getId());
        response.setIndexStatus(entity.getIndexStatus());
        response.setActiveRevision(entity.getActiveRevision());
        response.setIndexedAt(entity.getIndexedAt());
        if (task == null) {
            response.setStatus(entity.getIndexStatus());
            response.setErrorMessage(entity.getIndexError());
            return response;
        }
        response.setTaskId(task.getId());
        response.setStatus(task.getStatus());
        response.setStage(task.getStage());
        response.setAttempts(task.getAttempts());
        response.setMaxAttempts(task.getMaxAttempts());
        response.setErrorMessage(task.getErrorMessage() == null
                ? entity.getIndexError() : task.getErrorMessage());
        return response;
    }

    private KnowledgeChunkResponse toChunkResponse(KnowledgeChunk chunk) {
        KnowledgeChunkResponse response = new KnowledgeChunkResponse();
        response.setId(chunk.getId());
        response.setRevision(chunk.getRevision());
        response.setChunkIndex(chunk.getChunkIndex());
        response.setHeading(chunk.getHeading());
        response.setContent(chunk.getContent());
        response.setCharCount(chunk.getCharCount());
        response.setEmbeddingModel(chunk.getEmbeddingModel());
        response.setVectorId(chunk.getVectorId());
        response.setVectorStatus(chunk.getVectorStatus());
        response.setLastError(chunk.getLastError());
        response.setIndexedAt(chunk.getIndexedAt());
        return response;
    }

    private void dispatchAfterCommit(final Long taskId) {
        if (TransactionSynchronizationManager.isSynchronizationActive()
                && TransactionSynchronizationManager.isActualTransactionActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronizationAdapter() {
                @Override
                public void afterCommit() {
                    worker.processAsync(taskId);
                }
            });
        } else {
            worker.processAsync(taskId);
        }
    }
}
