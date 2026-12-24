package com.aiops.assistant.service;

import com.aiops.assistant.dto.AlertResponse;
import com.aiops.assistant.dto.AlertStatsResponse;
import com.aiops.assistant.dto.AlertmanagerWebhookPayload;
import com.aiops.assistant.dto.WebhookIngestResult;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface AlertService {

    /**
     * 接收一批 webhook 推送的告警，逐条独立事务幂等处理。
     *
     * <p>返回逐条结果：单条永久性错误被隔离并记入结果（不应让投递方无限重试），
     * 瞬时数据库故障标记 retryable（调用方返回 5xx 触发重投）。
     */
    WebhookIngestResult ingestWebhook(AlertmanagerWebhookPayload payload, String rawJson);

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

    /**
     * 归属校验的唯一入口：告警不存在或当前用户无权限时抛 NotFoundException（404）。
     *
     * <p>任何"以 alertId 为参数、会消耗资源或写数据"的入口（例如手动诊断）都必须先调用它，
     * 不允许各自复制一份归属判断，否则一旦规则变化就会出现越权缺口。
     */
    void assertAccessible(Long alertId, Long creatorId);

    /** 手动 ACK。 */
    AlertResponse acknowledge(Long id, Long userId);

    /** 手动 Resolve。 */
    AlertResponse resolve(Long id, Long userId);

    /** 按 creatorId 维度的聚合统计。 */
    AlertStatsResponse stats(Long creatorId);
}
