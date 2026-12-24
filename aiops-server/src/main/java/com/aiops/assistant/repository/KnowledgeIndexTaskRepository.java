package com.aiops.assistant.repository;

import com.aiops.assistant.entity.KnowledgeIndexTask;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface KnowledgeIndexTaskRepository extends JpaRepository<KnowledgeIndexTask, Long> {

    /**
     * 超时任务恢复：条件更新，仅当任务此刻仍是 RUNNING 且最后更新时间早于 deadline 时，
     * 才退回 PENDING 重新排队；返回受影响行数。
     *
     * <p>为什么不能用"读改写"（findById → setStatus → save）：读到 RUNNING 之后，
     * Worker 可能已经把任务写成 SUCCESS / FAILED / CANCELLED，再 save 会把终态"复活"成
     * PENDING，导致已完成（甚至已取消）的任务被重新执行。把状态判断放进 UPDATE 的
     * WHERE 条件后，影响 0 行就代表状态已变化、本次无需恢复，也不会覆盖任何终态。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE KnowledgeIndexTask t SET t.status = 'PENDING', t.nextRetryAt = :now, t.endedAt = NULL "
            + "WHERE t.id = :id AND t.status = 'RUNNING' AND t.updatedAt <= :deadline")
    int requeueStaleRunning(@Param("id") Long id,
                            @Param("now") LocalDateTime now,
                            @Param("deadline") LocalDateTime deadline);

    List<KnowledgeIndexTask> findByKnowledgeIdAndStatusIn(Long knowledgeId, Collection<String> statuses);

    List<KnowledgeIndexTask> findByKnowledgeIdAndOperationAndStatusIn(
            Long knowledgeId, String operation, Collection<String> statuses);

    List<KnowledgeIndexTask> findTop20ByStatusAndNextRetryAtLessThanEqualOrderByIdAsc(
            String status, LocalDateTime now);

    List<KnowledgeIndexTask> findTop20ByStatusAndUpdatedAtBeforeOrderByIdAsc(
            String status, LocalDateTime deadline);

    Optional<KnowledgeIndexTask> findFirstByKnowledgeIdAndOperationOrderByIdDesc(
            Long knowledgeId, String operation);
}
