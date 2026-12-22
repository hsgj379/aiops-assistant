package com.aiops.assistant.event;

import com.aiops.assistant.service.IncidentService;
import org.junit.jupiter.api.Test;

import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * Incident 事件监听器单测：
 * 1. 监听器只做转发，聚合/关闭逻辑由 IncidentService 的 @Transactional 方法执行（独立 Bean 避免自调用）；
 * 2. 下游抛异常时监听器必须吞掉并记录，不能把异常抛回 Spring 事件链路。
 */
class IncidentEventListenerTest {

    @Test
    void firingEventDelegatesToIncidentService() {
        IncidentService service = mock(IncidentService.class);
        IncidentEventListener listener = new IncidentEventListener(service);

        listener.onAlertFiringEvent(new AlertFiringEvent(42L));

        verify(service).onAlertFiring(42L);
    }

    @Test
    void resolvedEventDelegatesToIncidentService() {
        IncidentService service = mock(IncidentService.class);
        IncidentEventListener listener = new IncidentEventListener(service);

        listener.onAlertResolvedEvent(new AlertResolvedEvent(43L));

        verify(service).onAlertResolved(43L);
    }

    @Test
    void failuresAreSwallowedSoEventPipelineStaysHealthy() {
        IncidentService service = mock(IncidentService.class);
        doThrow(new RuntimeException("db down")).when(service).onAlertFiring(1L);
        IncidentEventListener listener = new IncidentEventListener(service);

        listener.onAlertFiringEvent(new AlertFiringEvent(1L));

        verify(service).onAlertFiring(1L);
    }
}
