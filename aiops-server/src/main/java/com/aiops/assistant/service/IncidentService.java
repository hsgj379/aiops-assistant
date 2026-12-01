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

    Page<IncidentResponse> list(Long creatorId, String status, Pageable pageable);

    /** 详情 —— 含关联告警 ID 列表。归属校验同 Alert。 */
    IncidentDetailResponse getDetail(Long id, Long creatorId);

    IncidentResponse acknowledge(Long id, Long userId);

    IncidentResponse resolve(Long id, Long userId);
}
