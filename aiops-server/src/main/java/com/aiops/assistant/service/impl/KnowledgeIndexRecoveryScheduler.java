package com.aiops.assistant.service.impl;

import com.aiops.assistant.config.RagProperties;
import com.aiops.assistant.entity.KnowledgeIndexTask;
import com.aiops.assistant.repository.KnowledgeIndexTaskRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

@Component
public class KnowledgeIndexRecoveryScheduler {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeIndexRecoveryScheduler.class);
    private static final String PENDING = "PENDING";
    private static final String RUNNING = "RUNNING";

    private final KnowledgeIndexTaskRepository taskRepository;
    private final RagProperties ragProperties;
    private final TransactionTemplate transactionTemplate;
    private final KnowledgeIndexWorker worker;

    public KnowledgeIndexRecoveryScheduler(KnowledgeIndexTaskRepository taskRepository,
                                           RagProperties ragProperties,
                                           TransactionTemplate transactionTemplate,
                                           KnowledgeIndexWorker worker) {
        this.taskRepository = taskRepository;
        this.ragProperties = ragProperties;
        this.transactionTemplate = transactionTemplate;
        this.worker = worker;
    }

    @Scheduled(fixedDelayString = "${aiops.rag.recovery-scan-ms:5000}")
    public void recover() {
        final List<Long> taskIds = new ArrayList<Long>();
        try {
            transactionTemplate.executeWithoutResult(status -> {
                LocalDateTime now = LocalDateTime.now();
                Set<Long> ids = new LinkedHashSet<Long>();
                List<KnowledgeIndexTask> pending = taskRepository
                        .findTop20ByStatusAndNextRetryAtLessThanEqualOrderByIdAsc(PENDING, now);
                for (KnowledgeIndexTask task : pending) {
                    ids.add(task.getId());
                }

                LocalDateTime staleDeadline = now.minusNanos(
                        Math.max(0L, ragProperties.getRecoveryStaleMs()) * 1000000L);
                List<KnowledgeIndexTask> stale = taskRepository
                        .findTop20ByStatusAndUpdatedAtBeforeOrderByIdAsc(RUNNING, staleDeadline);
                for (KnowledgeIndexTask task : stale) {
                    task.setStatus(PENDING);
                    task.setNextRetryAt(now);
                    task.setEndedAt(null);
                    taskRepository.save(task);
                    ids.add(task.getId());
                }
                taskIds.addAll(ids);
            });
        } catch (RuntimeException ex) {
            log.warn("索引恢复扫描失败，errorType={}", ex.getClass().getSimpleName());
            return;
        }

        // TransactionTemplate 已提交后才异步提交，避免 Worker 读取不到状态变更。
        for (Long taskId : taskIds) {
            worker.processAsync(taskId);
        }
    }
}
