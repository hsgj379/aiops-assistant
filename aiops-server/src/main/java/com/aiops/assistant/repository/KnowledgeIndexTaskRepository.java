package com.aiops.assistant.repository;

import com.aiops.assistant.entity.KnowledgeIndexTask;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface KnowledgeIndexTaskRepository extends JpaRepository<KnowledgeIndexTask, Long> {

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
