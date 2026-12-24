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

/**
 * 索引任务恢复调度：把"到期未执行"的 PENDING 任务与"超时未收尾"的 RUNNING 任务重新排队。
 *
 * <p>超时恢复采用<b>条件更新</b>（{@link KnowledgeIndexTaskRepository#requeueStaleRunning}）：
 * 只有任务此刻仍然处于 RUNNING、且最后更新时间早于超时阈值时才退回 PENDING；
 * 若 Worker 已经把任务写成 SUCCESS / FAILED / CANCELLED，则影响 0 行、本轮不做任何恢复。
 * 这样既不会把终态"复活"，也不会覆盖并发写入的终态。
 */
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
        final LocalDateTime now = LocalDateTime.now();
        final LocalDateTime staleDeadline = now.minusNanos(
                Math.max(0L, ragProperties.getRecoveryStaleMs()) * 1000000L);
        try {
            transactionTemplate.executeWithoutResult(status -> {
                Set<Long> ids = new LinkedHashSet<Long>();
                List<KnowledgeIndexTask> pending = taskRepository
                        .findTop20ByStatusAndNextRetryAtLessThanEqualOrderByIdAsc(PENDING, now);
                for (KnowledgeIndexTask task : pending) {
                    ids.add(task.getId());
                }

                List<KnowledgeIndexTask> stale = taskRepository
                        .findTop20ByStatusAndUpdatedAtBeforeOrderByIdAsc(RUNNING, staleDeadline);
                for (KnowledgeIndexTask task : stale) {
                    Long id = task.getId();
                    if (id == null) {
                        continue;
                    }
                    if (taskRepository.requeueStaleRunning(id, now, staleDeadline) == 1) {
                        ids.add(id);
                    } else {
                        // 状态已变化（已完成 / 已失败 / 被取消），本次不恢复，更不覆盖终态
                        log.debug("索引任务已不在 RUNNING 超时态，跳过恢复: taskId={}", id);
                    }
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
