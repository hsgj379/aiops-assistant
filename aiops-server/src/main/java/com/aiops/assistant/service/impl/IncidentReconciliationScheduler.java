package com.aiops.assistant.service.impl;

import com.aiops.assistant.repository.AlertRepository;
import com.aiops.assistant.repository.IncidentRepository;
import com.aiops.assistant.service.IncidentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Incident 一致性对账调度（事件丢失的补偿机制）。
 *
 * <p>为什么不是 Outbox：
 * 告警与 Incident 的最终状态都落在 MySQL 里（{@code alerts.status}、{@code incidents.status}、
 * {@code alert_incidents} 绑定表），Spring Event 只承担"立即唤醒"，不承担事实来源。
 * 因此只要有一个"按 DB 现状收敛"的对账任务，事件丢失（监听器抛异常、线程池拒绝、
 * AFTER_COMMIT 之后进程崩溃）都能被幂等的补做，不需要引入事件表 + 投递状态机 + 死信队列
 * 这套额外的复杂度和新的失败模式。
 *
 * <p>对账三件事（全部按 DB 现状反查，不依赖"事件是否送达"）：
 * <ol>
 *   <li>{@code FIRING/ACKED} 但从未绑定过 Incident 的告警 → 重新聚合（{@link IncidentService#onAlertFiring}）；</li>
 *   <li>{@code FIRING/ACKED} 却绑定在终态（RESOLVED/CLOSED）Incident 上的告警 → 同样交给
 *       {@link IncidentService#onAlertFiring}，由它走"重新打开 Incident"分支。
 *       这是"告警重新 FIRING 时事件丢失"的补偿盲区：告警在库里是活跃的、Incident 已关闭，
 *       只看"未绑定"的查询永远发现不了；</li>
 *   <li>仍活动但已无活跃告警的 Incident → 自动关闭（{@link IncidentService#closeIfNoActiveAlerts}）。</li>
 * </ol>
 * 三个动作都幂等，重复执行只会得出同样的结论。
 */
@Component
public class IncidentReconciliationScheduler {

    private static final Logger log = LoggerFactory.getLogger(IncidentReconciliationScheduler.class);

    private final AlertRepository alertRepository;
    private final IncidentRepository incidentRepository;
    private final IncidentService incidentService;
    private final int batchSize;

    public IncidentReconciliationScheduler(AlertRepository alertRepository,
                                          IncidentRepository incidentRepository,
                                          IncidentService incidentService,
                                          @Value("${aiops.incident.reconcile-batch-size:200}") int batchSize) {
        this.alertRepository = alertRepository;
        this.incidentRepository = incidentRepository;
        this.incidentService = incidentService;
        this.batchSize = batchSize <= 0 ? 200 : batchSize;
    }

    @Scheduled(fixedDelayString = "${aiops.incident.reconcile-interval-ms:60000}",
            initialDelayString = "${aiops.incident.reconcile-initial-delay-ms:30000}")
    public void reconcile() {
        int repaired = 0;
        int reopened = 0;
        int closed = 0;

        List<Long> unboundAlertIds = alertRepository.findActiveAlertIdsWithoutIncident(batchSize);
        for (Long alertId : unboundAlertIds) {
            try {
                incidentService.onAlertFiring(alertId);
                repaired++;
            } catch (Exception ex) {
                // 单条失败不影响其他条；下一轮对账仍会重试同一条（幂等）
                log.error("对账补聚合失败: alertId={}, error={}", alertId, ex.getMessage(), ex);
            }
        }

        // 补偿盲区：告警已绑定 Incident，但该 Incident 已被恢复关闭，而告警此刻仍是活跃的。
        // 这类残留只有"告警活跃 + 绑定 Incident 非活动"的反查能发现。
        List<Long> staleBoundAlertIds =
                alertRepository.findActiveAlertIdsBoundToInactiveIncident(batchSize);
        for (Long alertId : staleBoundAlertIds) {
            try {
                incidentService.onAlertFiring(alertId);
                reopened++;
            } catch (Exception ex) {
                log.error("对账重开 Incident 失败: alertId={}, error={}", alertId, ex.getMessage(), ex);
            }
        }

        List<Long> staleIncidentIds = incidentRepository.findActiveIncidentIdsWithoutActiveAlerts(batchSize);
        for (Long incidentId : staleIncidentIds) {
            try {
                if (incidentService.closeIfNoActiveAlerts(incidentId)) {
                    closed++;
                }
            } catch (Exception ex) {
                log.error("对账关闭 Incident 失败: incidentId={}, error={}", incidentId, ex.getMessage(), ex);
            }
        }

        if (repaired > 0 || reopened > 0 || closed > 0) {
            log.info("Incident 对账完成: 补聚合={}, 重开={}, 自动关闭={}", repaired, reopened, closed);
        }
    }
}
