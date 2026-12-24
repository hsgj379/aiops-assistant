package com.aiops.assistant.repository;

import com.aiops.assistant.entity.Alert;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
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

    /**
     * 条件 ACK：仅当当前状态为 FIRING 时生效。
     *
     * <p>用"读改写"（findById → setStatus → save）会与 webhook 的状态更新互相覆盖，
     * 因此改成数据库层条件更新：影响 0 行即代表状态已被并发修改，由上层返回 409。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Alert a SET a.status = 'ACKED', a.acknowledgedBy = :userId, a.acknowledgedAt = :now "
            + "WHERE a.id = :id AND a.status = 'FIRING'")
    int acknowledgeIfFiring(@Param("id") Long id, @Param("userId") Long userId, @Param("now") LocalDateTime now);

    /**
     * 条件 Resolve：仅当当前状态为 FIRING / ACKED 时生效，避免覆盖并发写入的 RESOLVED 与 CLOSED。
     */
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("UPDATE Alert a SET a.status = 'RESOLVED', a.resolvedBy = :userId, a.recoveredAt = :now "
            + "WHERE a.id = :id AND a.status IN ('FIRING', 'ACKED')")
    int resolveIfActive(@Param("id") Long id, @Param("userId") Long userId, @Param("now") LocalDateTime now);

    /**
     * 对账用：处于活跃状态但尚未绑定任何 Incident 的告警 ID（按 id 升序取前 N 条）。
     * 事件只是"通知"，DB 里的状态才是事实来源，失联的聚合由对账任务补齐。
     */
    @Query(value = "SELECT a.id FROM alerts a WHERE a.status IN ('FIRING', 'ACKED') "
            + "AND NOT EXISTS (SELECT 1 FROM alert_incidents ai WHERE ai.alert_id = a.id) "
            + "ORDER BY a.id LIMIT :limit", nativeQuery = true)
    List<Long> findActiveAlertIdsWithoutIncident(@Param("limit") int limit);

    /**
     * 对账用：处于活跃状态（FIRING/ACKED）、但所绑定 Incident 已经进入终态（RESOLVED/CLOSED）的告警 ID。
     *
     * <p>这是"告警重新 FIRING 时事件丢失"留下的典型残留：告警在 DB 里仍是活跃的，
     * 但它挂着的 Incident 早已被恢复关闭。只查"从未绑定 Incident"的告警发现不了这种情况，
     * 因此必须按 DB 现状（告警活跃 + Incident 非活动）反查，再交给
     * {@code IncidentService#onAlertFiring} 走"重新打开 Incident"的分支。
     */
    @Query(value = "SELECT DISTINCT a.id FROM alerts a "
            + "JOIN alert_incidents ai ON ai.alert_id = a.id "
            + "JOIN incidents i ON i.id = ai.incident_id "
            + "WHERE a.status IN ('FIRING', 'ACKED') AND i.status IN ('RESOLVED', 'CLOSED') "
            + "ORDER BY a.id LIMIT :limit", nativeQuery = true)
    List<Long> findActiveAlertIdsBoundToInactiveIncident(@Param("limit") int limit);

    /**
     * 对账用：某 Incident 下是否还存在活跃（FIRING/ACKED）告警。
     */
    @Query(value = "SELECT COUNT(*) FROM alert_incidents ai JOIN alerts a ON a.id = ai.alert_id "
            + "WHERE ai.incident_id = :incidentId AND a.status IN ('FIRING', 'ACKED')", nativeQuery = true)
    long countActiveAlertsByIncidentId(@Param("incidentId") Long incidentId);
}
