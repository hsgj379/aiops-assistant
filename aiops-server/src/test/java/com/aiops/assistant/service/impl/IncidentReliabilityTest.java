package com.aiops.assistant.service.impl;

import com.aiops.assistant.config.WebhookProperties;
import com.aiops.assistant.entity.Alert;
import com.aiops.assistant.entity.AlertIncident;
import com.aiops.assistant.entity.Incident;
import com.aiops.assistant.repository.AlertIncidentRepository;
import com.aiops.assistant.repository.AlertRepository;
import com.aiops.assistant.repository.IncidentRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Incident 聚合可靠性：抖动重开、重复事件幂等、人工操作人不被覆写、对账关闭。
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class IncidentReliabilityTest {

    @Mock
    private IncidentRepository incidentRepository;
    @Mock
    private AlertRepository alertRepository;
    @Mock
    private AlertIncidentRepository alertIncidentRepository;

    private IncidentServiceImpl service;

    @BeforeEach
    void setUp() {
        WebhookProperties props = new WebhookProperties();
        service = new IncidentServiceImpl(incidentRepository, alertRepository,
                alertIncidentRepository, props);
    }

    @Test
    void resolvedIncident_isReopenedWhenAlertFiresAgain() {
        Incident bound = incident(7L, "RESOLVED");
        bound.setResolvedBy(99L);
        bound.setResolvedAt(LocalDateTime.now().minusHours(2));
        bound.setAcknowledgedBy(99L);
        givenBound(11L, bound);

        service.onAlertFiring(11L);

        ArgumentCaptor<Incident> saved = ArgumentCaptor.forClass(Incident.class);
        verify(incidentRepository).save(saved.capture());
        assertEquals("OPEN", saved.getValue().getStatus());
        assertEquals(Long.valueOf(7L), saved.getValue().getId());
        assertNull(saved.getValue().getResolvedBy());
        assertNull(saved.getValue().getResolvedAt());
        assertNull(saved.getValue().getAcknowledgedBy());
        assertEquals("CRITICAL", saved.getValue().getSeverity());
    }

    @Test
    void activeIncident_isNotDuplicatedWhenSameAlertFiresAgain() {
        givenBound(11L, incident(7L, "OPEN"));

        service.onAlertFiring(11L);

        verify(incidentRepository, never()).save(any(Incident.class));
        verify(alertIncidentRepository, never()).save(any(AlertIncident.class));
    }

    @Test
    void closedIncident_bindingIsClearedAndNewIncidentCreated() {
        givenBound(11L, incident(7L, "CLOSED"));
        when(incidentRepository.save(any(Incident.class))).thenAnswer(invocation -> {
            Incident created = invocation.getArgument(0);
            created.setId(8L);
            return created;
        });

        service.onAlertFiring(11L);

        verify(alertIncidentRepository).deleteByAlertId(11L);
        ArgumentCaptor<Incident> saved = ArgumentCaptor.forClass(Incident.class);
        verify(incidentRepository).save(saved.capture());
        assertEquals(Long.valueOf(8L), saved.getValue().getId());
        assertEquals("OPEN", saved.getValue().getStatus());
        verify(alertIncidentRepository).save(any(AlertIncident.class));
    }

    @Test
    void danglingBinding_isCleanedInsteadOfCrashing() {
        when(alertRepository.findById(11L)).thenReturn(Optional.of(firingAlert(11L)));
        AlertIncident binding = new AlertIncident();
        binding.setAlertId(11L);
        binding.setIncidentId(7L);
        when(alertIncidentRepository.findByAlertId(11L)).thenReturn(Optional.of(binding));
        when(incidentRepository.findById(7L)).thenReturn(Optional.empty());
        when(incidentRepository.findOpenByServiceAndWindow(anyLong(), any(), any(), any()))
                .thenReturn(Collections.emptyList());
        when(incidentRepository.save(any(Incident.class))).thenAnswer(invocation -> {
            Incident created = invocation.getArgument(0);
            created.setId(21L);
            return created;
        });

        service.onAlertFiring(11L);

        verify(alertIncidentRepository).deleteByAlertId(11L);
        verify(incidentRepository).save(any(Incident.class));
    }

    @Test
    void resolvedEvent_onTerminalIncident_isIdempotentAndKeepsHumanResolver() {
        Incident humanResolved = incident(7L, "RESOLVED");
        humanResolved.setResolvedBy(42L);
        humanResolved.setResolvedAt(LocalDateTime.now().minusMinutes(5));
        givenBound(11L, humanResolved);

        service.onAlertResolved(11L);

        verify(incidentRepository, never()).save(any(Incident.class));
        assertEquals(Long.valueOf(42L), humanResolved.getResolvedBy());
    }

    @Test
    void resolvedEvent_keepsIncidentOpenWhileOtherAlertsStayActive() {
        Incident open = incident(7L, "OPEN");
        givenBound(11L, open);
        when(alertIncidentRepository.findAlertIdsByIncidentId(7L))
                .thenReturn(Collections.singletonList(12L));
        when(alertRepository.countByIdInAndStatusIn(any(), any())).thenReturn(1L);

        service.onAlertResolved(11L);

        assertEquals("OPEN", open.getStatus());
        verify(incidentRepository).save(open);
    }

    @Test
    void resolvedEvent_closesIncidentWhenLastActiveAlertRecovers() {
        Incident open = incident(7L, "OPEN");
        givenBound(11L, open);
        when(alertIncidentRepository.findAlertIdsByIncidentId(7L))
                .thenReturn(Collections.singletonList(12L));
        when(alertRepository.countByIdInAndStatusIn(any(), any())).thenReturn(0L);

        service.onAlertResolved(11L);

        assertEquals("RESOLVED", open.getStatus());
        assertNull(open.getResolvedBy());
    }

    @Test
    void closeIfNoActiveAlerts_skipsWhenActiveAlertsStillExist() {
        Incident open = incident(7L, "OPEN");
        when(incidentRepository.findById(7L)).thenReturn(Optional.of(open));
        when(alertRepository.countActiveAlertsByIncidentId(7L)).thenReturn(2L);

        assertFalse(service.closeIfNoActiveAlerts(7L));
        verify(incidentRepository, never()).save(any(Incident.class));
    }

    @Test
    void closeIfNoActiveAlerts_closesOpenIncidentWithoutActiveAlerts() {
        Incident open = incident(7L, "OPEN");
        when(incidentRepository.findById(7L)).thenReturn(Optional.of(open));
        when(alertRepository.countActiveAlertsByIncidentId(7L)).thenReturn(0L);

        assertTrue(service.closeIfNoActiveAlerts(7L));
        assertEquals("RESOLVED", open.getStatus());
    }

    @Test
    void closeIfNoActiveAlerts_isNoOpForTerminalIncident() {
        Incident resolved = incident(7L, "RESOLVED");
        when(incidentRepository.findById(7L)).thenReturn(Optional.of(resolved));

        assertFalse(service.closeIfNoActiveAlerts(7L));
        verify(incidentRepository, never()).save(any(Incident.class));
    }

    private void givenBound(Long alertId, Incident bound) {
        when(alertRepository.findById(alertId)).thenReturn(Optional.of(firingAlert(alertId)));
        AlertIncident binding = new AlertIncident();
        binding.setAlertId(alertId);
        binding.setIncidentId(bound.getId());
        when(alertIncidentRepository.findByAlertId(alertId)).thenReturn(Optional.of(binding));
        when(alertIncidentRepository.findIncidentIdByAlertId(alertId))
                .thenReturn(Optional.of(bound.getId()));
        when(alertIncidentRepository.countByIncidentId(bound.getId())).thenReturn(1L);
        when(incidentRepository.findById(bound.getId())).thenReturn(Optional.of(bound));
    }

    private static Alert firingAlert(Long id) {
        Alert a = new Alert();
        a.setId(id);
        a.setName("HighCPU");
        a.setStatus("FIRING");
        a.setSeverity("CRITICAL");
        a.setService("order-service");
        a.setStartedAt(LocalDateTime.now().minusMinutes(10));
        a.setFiredAt(LocalDateTime.now());
        return a;
    }

    private static Incident incident(Long id, String status) {
        Incident i = new Incident();
        i.setId(id);
        i.setStatus(status);
        i.setService("order-service");
        i.setSeverity("MAJOR");
        i.setAlertCount(1);
        i.setLastFiredAt(LocalDateTime.now().minusMinutes(10));
        return i;
    }
}
