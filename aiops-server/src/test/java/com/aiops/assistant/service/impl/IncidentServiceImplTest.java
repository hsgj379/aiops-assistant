package com.aiops.assistant.service.impl;

import com.aiops.assistant.common.ConflictException;
import com.aiops.assistant.config.WebhookProperties;
import com.aiops.assistant.entity.Alert;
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

import java.util.Arrays;
import java.util.Collections;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class IncidentServiceImplTest {

    @Mock
    private IncidentRepository incidentRepository;
    @Mock
    private AlertRepository alertRepository;
    @Mock
    private AlertIncidentRepository alertIncidentRepository;

    private IncidentServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new IncidentServiceImpl(incidentRepository, alertRepository,
                alertIncidentRepository, new WebhookProperties());
    }

    @Test
    void autoCloseLeavesResolvedByNullForSystemResolution() {
        Alert alert = new Alert();
        alert.setId(42L);
        alert.setStatus("RESOLVED");
        Incident incident = new Incident();
        incident.setId(9L);
        incident.setStatus("OPEN");
        when(alertRepository.findById(42L)).thenReturn(Optional.of(alert));
        when(alertIncidentRepository.findIncidentIdByAlertId(42L)).thenReturn(Optional.of(9L));
        when(incidentRepository.findById(9L)).thenReturn(Optional.of(incident));
        when(alertIncidentRepository.findAlertIdsByIncidentId(9L)).thenReturn(Collections.singletonList(42L));
        when(alertRepository.countByIdInAndStatusIn(Collections.singletonList(42L),
                Arrays.asList("FIRING", "ACKED"))).thenReturn(0L);

        service.onAlertResolved(42L);

        ArgumentCaptor<Incident> saved = ArgumentCaptor.forClass(Incident.class);
        verify(incidentRepository).save(saved.capture());
        assertEquals("RESOLVED", saved.getValue().getStatus());
        assertNull(saved.getValue().getResolvedBy());
        assertNotNull(saved.getValue().getResolvedAt());
    }

    @Test
    void acknowledgeResolvedIncidentThrowsConflict() {
        Incident closed = new Incident();
        closed.setId(15L);
        closed.setStatus("RESOLVED");
        when(incidentRepository.findById(15L)).thenReturn(Optional.of(closed));

        assertThrows(ConflictException.class, () -> service.acknowledge(15L, 7L));

        verify(incidentRepository, never()).save(any(Incident.class));
    }
}
