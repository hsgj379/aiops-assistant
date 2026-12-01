package com.aiops.assistant.event;

/**
 * 告警从 FIRING/ACKED 转为 RESOLVED 时触发。
 * IncidentServiceImpl 监听后检查关联 Incident 是否需要一并自动关闭。
 */
public class AlertResolvedEvent {

    private final Long alertId;

    public AlertResolvedEvent(Long alertId) {
        this.alertId = alertId;
    }

    public Long getAlertId() {
        return alertId;
    }
}
