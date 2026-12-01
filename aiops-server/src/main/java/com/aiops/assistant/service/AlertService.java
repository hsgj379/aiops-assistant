package com.aiops.assistant.service;

import com.aiops.assistant.dto.AlertResponse;
import com.aiops.assistant.dto.AlertStatsResponse;
import com.aiops.assistant.dto.AlertmanagerWebhookPayload;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface AlertService {

    /**
     * 接收一批 webhook 推送的告警，逐条幂等处理。
     */
    void ingestWebhook(AlertmanagerWebhookPayload payload, String rawJson);

    /**
     * 单条告警幂等处理 —— 入口；内部调用 handleAlertItem(AlertItem, String)。
     * 事务提交后发布 AlertFiringEvent / AlertResolvedEvent。
     */
    void handleAlertItem(AlertmanagerWebhookPayload.AlertItem item, String rawJson);

    /**
     * 分页列表带筛选。creatorId=null 时查询 creatorId 为 null 的系统告警 + 归属本人的告警。
     */
    Page<AlertResponse> list(Long creatorId, String severity, String status, String service, Pageable pageable);

    /**
     * 详情 —— 归属校验，不存在或无权限抛 NotFoundException 返回 404。
     */
    AlertResponse getDetail(Long id, Long creatorId);

    /** 手动 ACK。 */
    AlertResponse acknowledge(Long id, Long userId);

    /** 手动 Resolve。 */
    AlertResponse resolve(Long id, Long userId);

    /** 按 creatorId 维度的聚合统计。 */
    AlertStatsResponse stats(Long creatorId);
}
