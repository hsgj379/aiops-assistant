package com.aiops.assistant.event;

import com.aiops.assistant.service.IncidentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

/**
 * 告警事件 → Incident 聚合的异步监听器（事务提交后消费）。
 *
 * <p>为什么必须拆成独立 Bean：
 * 监听器要在 AFTER_COMMIT 后调用 {@link IncidentService} 的 {@code @Transactional} 方法。
 * 如果监听器和 {@code onAlertFiring} / {@code onAlertResolved} 写在同一个类里，
 * 方法体内直接 {@code this.onAlertFiring(...)} 是自调用，不会经过 Spring AOP 代理，
 * {@code @Transactional} 会静默失效——聚合过程中的多次写库退化成各自独立的事务，
 * 中途失败就可能留下「Incident 已建但关联关系未建」的半成品。
 * 拆成独立 Bean 后调用经过代理，事务边界真正生效。
 *
 * <p>线程池用 {@code incidentExecutor}，与诊断线程池隔离，避免 AI 慢调用拖慢事件聚合。
 */
@Component
public class IncidentEventListener {

    private static final Logger log = LoggerFactory.getLogger(IncidentEventListener.class);

    private final IncidentService incidentService;

    public IncidentEventListener(IncidentService incidentService) {
        this.incidentService = incidentService;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Async("incidentExecutor")
    public void onAlertFiringEvent(AlertFiringEvent event) {
        try {
            incidentService.onAlertFiring(event.getAlertId());
        } catch (Exception ex) {
            log.error("Incident 聚合失败: alertId={}, error={}", event.getAlertId(), ex.getMessage(), ex);
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    @Async("incidentExecutor")
    public void onAlertResolvedEvent(AlertResolvedEvent event) {
        try {
            incidentService.onAlertResolved(event.getAlertId());
        } catch (Exception ex) {
            log.error("Incident 自动关闭检查失败: alertId={}, error={}", event.getAlertId(), ex.getMessage(), ex);
        }
    }
}
