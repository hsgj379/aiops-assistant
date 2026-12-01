package com.aiops.assistant.event;

/**
 * 告警进入 FIRING 状态（新建或从 RESOLVED 重新触发）时触发。
 * 在 AlertService.handleAlertItem 事务提交后通过 @TransactionalEventListener 异步触发，
 * 由 DiagnosisServiceImpl 和 IncidentServiceImpl 各自监听实现解耦。
 */
public class AlertFiringEvent {

    private final Long alertId;

    public AlertFiringEvent(Long alertId) {
        this.alertId = alertId;
    }

    public Long getAlertId() {
        return alertId;
    }
}
