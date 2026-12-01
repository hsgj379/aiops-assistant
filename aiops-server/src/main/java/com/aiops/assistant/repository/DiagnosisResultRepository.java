package com.aiops.assistant.repository;

import com.aiops.assistant.entity.DiagnosisResult;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface DiagnosisResultRepository extends JpaRepository<DiagnosisResult, Long> {

    List<DiagnosisResult> findByAlertIdOrderByCreatedAtDesc(Long alertId);

    Optional<DiagnosisResult> findFirstByAlertIdOrderByCreatedAtDesc(Long alertId);

    Page<DiagnosisResult> findByCreatorIdOrderByCreatedAtDesc(Long creatorId, Pageable pageable);

    Page<DiagnosisResult> findByCreatorIdAndStatusOrderByCreatedAtDesc(Long creatorId, String status, Pageable pageable);

    long countByAlertIdAndStatusIn(Long alertId, List<String> statuses);

    Optional<DiagnosisResult> findByAlertIdAndStatusInOrderByCreatedAtDesc(Long alertId, List<String> statuses);
}
