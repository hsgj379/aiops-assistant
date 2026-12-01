package com.aiops.assistant.repository;

import com.aiops.assistant.entity.AlertIncident;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface AlertIncidentRepository extends JpaRepository<AlertIncident, Long> {

    Optional<AlertIncident> findByAlertId(Long alertId);

    List<AlertIncident> findByIncidentId(Long incidentId);

    long countByIncidentId(Long incidentId);

    @Query("SELECT ai.incidentId FROM AlertIncident ai WHERE ai.alertId = :alertId")
    Optional<Long> findIncidentIdByAlertId(@Param("alertId") Long alertId);

    /** 返回某 Incident 下所有 Alert 的 ID 列表。 */
    @Query("SELECT ai.alertId FROM AlertIncident ai WHERE ai.incidentId = :incidentId")
    List<Long> findAlertIdsByIncidentId(@Param("incidentId") Long incidentId);

    @Modifying
    void deleteByAlertId(Long alertId);
}
