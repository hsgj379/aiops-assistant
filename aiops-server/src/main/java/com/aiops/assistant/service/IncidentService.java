package com.aiops.assistant.service;

import com.aiops.assistant.dto.IncidentDetailResponse;
import com.aiops.assistant.dto.IncidentResponse;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface IncidentService {

    /** 新 FIRING 告警触发聚合。 */
    void onAlertFiring(Long alertId);

    /** 告警 RESOLVED 触发 Incident 自动关闭检查。 */
    void onAlertResolved(Long alertId);

    /**
     * 一致性对账：Incident 仍处活动态但已无任何 FIRING/ACKED 告警时自动关闭。
     *
     * <p>用于补偿"恢复事件丢失"（@Async / AFTER_COMMIT 之后进程崩溃等），
     * 幂等：状态非活动或仍有活跃告警时直接返回 false。
     */
    boolean closeIfNoActiveAlerts(Long incidentId);

    Page<IncidentResponse> list(Long creatorId, String status, Pageable pageable);

    /** 详情 —— 含关联告警 ID 列表。归属校验同 Alert。 */
    IncidentDetailResponse getDetail(Long id, Long creatorId);

    IncidentResponse acknowledge(Long id, Long userId);

    IncidentResponse resolve(Long id, Long userId);
}
