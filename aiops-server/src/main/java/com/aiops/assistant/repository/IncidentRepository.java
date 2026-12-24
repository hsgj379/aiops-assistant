package com.aiops.assistant.repository;

import com.aiops.assistant.entity.Incident;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;

public interface IncidentRepository extends JpaRepository<Incident, Long> {

    Page<Incident> findByCreatorIdOrderByLastFiredAtDesc(Long creatorId, Pageable pageable);
    Page<Incident> findByCreatorIdAndStatusOrderByLastFiredAtDesc(Long creatorId, String status, Pageable pageable);
    List<Incident> findByCreatorIdAndStatusIn(Long creatorId, List<String> statuses);
    long countByCreatorIdAndStatus(Long creatorId, String status);

    /**
     * 按可见范围（creatorId IS NULL 或 creatorId = 本人）查询活动事件（OPEN/INVESTIGATING）。
     */
    @Query("SELECT i FROM Incident i WHERE (i.creatorId IS NULL OR i.creatorId = :creatorId) " +
            "AND i.status IN (:statuses) AND i.service = :service " +
            "AND i.lastFiredAt >= :since " +
            "ORDER BY i.lastFiredAt DESC")
    List<Incident> findOpenByServiceAndWindow(
            @Param("creatorId") Long creatorId,
            @Param("statuses") List<String> statuses,
            @Param("service") String service,
            @Param("since") LocalDateTime since);

    @Query("SELECT i FROM Incident i WHERE (i.creatorId IS NULL OR i.creatorId = :creatorId) " +
            "ORDER BY i.lastFiredAt DESC")
    Page<Incident> findVisibleByCreatorIdOrderByLastFiredAtDesc(
            @Param("creatorId") Long creatorId, Pageable pageable);

    @Query("SELECT i FROM Incident i WHERE (i.creatorId IS NULL OR i.creatorId = :creatorId) " +
            "AND i.status = :status " +
            "ORDER BY i.lastFiredAt DESC")
    Page<Incident> findVisibleByCreatorIdAndStatusOrderByLastFiredAtDesc(
            @Param("creatorId") Long creatorId, @Param("status") String status, Pageable pageable);

    /**
     * 对账用：处于活动态、已有关联告警、但已没有任何 FIRING/ACKED 告警的 Incident ID。
     *
     * <p>这些 Incident 本应已被"告警恢复"事件自动关闭，若事件丢失就会永久挂住，
     * 由对账调度按 ID 顺序分批收敛。
     */
    @Query(value = "SELECT i.id FROM incidents i "
            + "WHERE i.status IN ('OPEN', 'INVESTIGATING') "
            + "AND EXISTS (SELECT 1 FROM alert_incidents ai WHERE ai.incident_id = i.id) "
            + "AND NOT EXISTS (SELECT 1 FROM alert_incidents ai JOIN alerts a ON a.id = ai.alert_id "
            + "WHERE ai.incident_id = i.id AND a.status IN ('FIRING', 'ACKED')) "
            + "ORDER BY i.id LIMIT :limit", nativeQuery = true)
    List<Long> findActiveIncidentIdsWithoutActiveAlerts(@Param("limit") int limit);
}
