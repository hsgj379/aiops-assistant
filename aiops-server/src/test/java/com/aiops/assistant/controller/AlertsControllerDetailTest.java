package com.aiops.assistant.controller;

import com.aiops.assistant.dto.AlertResponse;
import com.aiops.assistant.dto.DiagnosisResultResponse;
import com.aiops.assistant.dto.UserInfoResponse;
import com.aiops.assistant.entity.DiagnosisResult;
import com.aiops.assistant.repository.AlertIncidentRepository;
import com.aiops.assistant.repository.DiagnosisResultRepository;
import com.aiops.assistant.service.AlertService;
import com.aiops.assistant.service.AuthService;
import com.aiops.assistant.service.DiagnosisService;
import com.aiops.assistant.service.IncidentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.Pageable;
import org.springframework.security.core.Authentication;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 告警详情接口的「最新诊断」可见性单测。
 *
 * <p>可见口径必须与诊断历史一致：creator_id IS NULL（系统自动诊断）或本人。
 * 不能用不区分归属的 findFirstByAlertIdOrderByCreatedAtDesc，否则同一告警下
 * 其他用户的手动诊断（MANUAL）会被泄露给当前用户。
 */
@ExtendWith(MockitoExtension.class)
class AlertsControllerDetailTest {

    @Mock
    private AlertService alertService;
    @Mock
    private DiagnosisService diagnosisService;
    @Mock
    private IncidentService incidentService;
    @Mock
    private DiagnosisResultRepository diagnosisResultRepository;
    @Mock
    private AlertIncidentRepository alertIncidentRepository;
    @Mock
    private AuthService authService;
    @Mock
    private Authentication authentication;

    private AlertsController controller;

    @BeforeEach
    void setUp() {
        controller = new AlertsController(alertService, diagnosisService, incidentService,
                diagnosisResultRepository, alertIncidentRepository, authService);
    }

    @Test
    void detail_usesVisibilityScopedQueryForLatestDiagnosis() {
        when(authentication.getName()).thenReturn("alice");
        UserInfoResponse me = org.mockito.Mockito.mock(UserInfoResponse.class);
        when(me.getId()).thenReturn(2L);
        when(authService.currentUser("alice")).thenReturn(me);
        when(alertService.getDetail(7L, 2L)).thenReturn(new AlertResponse());
        when(alertIncidentRepository.findIncidentIdByAlertId(7L)).thenReturn(Optional.empty());

        DiagnosisResult visible = new DiagnosisResult();
        visible.setId(11L);
        visible.setAlertId(7L);
        visible.setCreatorId(null); // 系统自动诊断，所有登录用户可见
        visible.setSource("AUTO");
        visible.setStatus("SUCCESS");
        List<DiagnosisResult> rows = Collections.singletonList(visible);
        when(diagnosisResultRepository.findVisibleByAlertIdOrderByCreatedAtDesc(eq(7L), eq(2L), any(Pageable.class)))
                .thenReturn(rows);

        Map<String, Object> detail = controller.detail(7L, authentication).getData();

        verify(diagnosisResultRepository)
                .findVisibleByAlertIdOrderByCreatedAtDesc(eq(7L), eq(2L), any(Pageable.class));
        verify(diagnosisResultRepository, never()).findFirstByAlertIdOrderByCreatedAtDesc(anyLong());
        assertSame(rows.get(0).getId(), ((DiagnosisResultResponse) detail.get("latestDiagnosis")).getId());
    }

    @Test
    void detail_omitsLatestDiagnosisWhenNoVisibleRecord() {
        when(authentication.getName()).thenReturn("bob");
        UserInfoResponse me = org.mockito.Mockito.mock(UserInfoResponse.class);
        when(me.getId()).thenReturn(3L);
        when(authService.currentUser("bob")).thenReturn(me);
        when(alertService.getDetail(8L, 3L)).thenReturn(new AlertResponse());
        when(alertIncidentRepository.findIncidentIdByAlertId(8L)).thenReturn(Optional.empty());
        when(diagnosisResultRepository.findVisibleByAlertIdOrderByCreatedAtDesc(eq(8L), eq(3L), any(Pageable.class)))
                .thenReturn(Collections.<DiagnosisResult>emptyList());

        Map<String, Object> detail = controller.detail(8L, authentication).getData();

        assertFalse(detail.containsKey("latestDiagnosis"));
    }
}
