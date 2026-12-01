package com.aiops.assistant.repository;

import com.aiops.assistant.entity.Alert;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import javax.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface AlertRepository extends JpaRepository<Alert, Long> {

    Optional<Alert> findByFingerprint(String fingerprint);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT a FROM Alert a WHERE a.fingerprint = :fp")
    Optional<Alert> findByFingerprintForUpdate(@Param("fp") String fingerprint);

    Page<Alert> findByCreatorIdOrderByFiredAtDesc(Long creatorId, Pageable pageable);

    Page<Alert> findByCreatorIdAndStatusOrderByFiredAtDesc(Long creatorId, String status, Pageable pageable);

    Page<Alert> findByCreatorIdAndSeverityOrderByFiredAtDesc(Long creatorId, String severity, Pageable pageable);

    Page<Alert> findByCreatorIdAndServiceOrderByFiredAtDesc(Long creatorId, String service, Pageable pageable);

    Page<Alert> findByCreatorIdAndSeverityAndStatusOrderByFiredAtDesc(
            Long creatorId, String severity, String status, Pageable pageable);

    Page<Alert> findByCreatorIdAndSeverityAndServiceOrderByFiredAtDesc(
            Long creatorId, String severity, String service, Pageable pageable);

    Page<Alert> findByCreatorIdAndStatusAndServiceOrderByFiredAtDesc(
            Long creatorId, String status, String service, Pageable pageable);

    List<Alert> findByCreatorId(Long creatorId);

    long countByCreatorIdAndStatus(Long creatorId, String status);

    long countByCreatorIdAndSeverity(Long creatorId, String severity);

    /** 查询活跃（FIRING/ACKED）告警中同一服务在时间窗口内的告警 */
    List<Alert> findByServiceAndStatusInAndStartedAtAfter(
            String service, List<String> statuses, LocalDateTime since);

    // ===== 归属可见性 OR 查询：creatorId = null (系统) OR creatorId = 指定用户 =====

    /** 可见的告警（creatorId IS NULL 或 creatorId = creatorIdParam），可带 severity/status/service 过滤。 */
    @Query("SELECT a FROM Alert a WHERE (a.creatorId IS NULL OR a.creatorId = :creatorId) " +
            "AND (:severity IS NULL OR a.severity = :severity) " +
            "AND (:status IS NULL OR a.status = :status) " +
            "AND (:service IS NULL OR a.service = :service) " +
            "ORDER BY a.firedAt DESC")
    Page<Alert> findVisibleByFilters(
            @Param("creatorId") Long creatorId,
            @Param("severity") String severity,
            @Param("status") String status,
            @Param("service") String service,
            Pageable pageable);

    long countByStatus(String status);

    long countByCreatorIdOrCreatorIdNull(Long creatorId);

    @Query("SELECT COUNT(a) FROM Alert a WHERE (a.creatorId = :creatorId OR a.creatorId IS NULL) AND a.status = :status")
    long countVisibleByStatus(@Param("creatorId") Long creatorId, @Param("status") String status);

    @Query("SELECT a.severity, COUNT(a) FROM Alert a GROUP BY a.severity")
    List<Object[]> countSeverityGroup();

    @Query("SELECT a.severity, COUNT(a) FROM Alert a WHERE a.creatorId IS NULL OR a.creatorId = :creatorId GROUP BY a.severity")
    List<Object[]> countSeverityGroupVisible(@Param("creatorId") Long creatorId);

    long countByIdInAndStatusIn(List<Long> ids, List<String> statuses);
}
