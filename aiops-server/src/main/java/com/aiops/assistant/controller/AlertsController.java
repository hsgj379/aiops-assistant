package com.aiops.assistant.controller;

import com.aiops.assistant.common.Result;
import com.aiops.assistant.dto.AlertResponse;
import com.aiops.assistant.dto.AlertStatsResponse;
import com.aiops.assistant.dto.DiagnosisResultResponse;
import com.aiops.assistant.dto.IncidentDetailResponse;
import com.aiops.assistant.entity.DiagnosisResult;
import com.aiops.assistant.repository.AlertIncidentRepository;
import com.aiops.assistant.repository.DiagnosisResultRepository;
import com.aiops.assistant.service.AlertService;
import com.aiops.assistant.service.AuthService;
import com.aiops.assistant.service.DiagnosisService;
import com.aiops.assistant.service.IncidentService;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.core.Authentication;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 告警查询与运维操作。JWT 鉴权 —— userId 只从认证上下文取，不信任客户端传入。
 */
@RestController
@RequestMapping("/api/alerts")
public class AlertsController {

    private final AlertService alertService;
    private final DiagnosisService diagnosisService;
    private final IncidentService incidentService;
    private final DiagnosisResultRepository diagnosisResultRepository;
    private final AlertIncidentRepository alertIncidentRepository;
    private final AuthService authService;

    public AlertsController(AlertService alertService,
                            DiagnosisService diagnosisService,
                            IncidentService incidentService,
                            DiagnosisResultRepository diagnosisResultRepository,
                            AlertIncidentRepository alertIncidentRepository,
                            AuthService authService) {
        this.alertService = alertService;
        this.diagnosisService = diagnosisService;
        this.incidentService = incidentService;
        this.diagnosisResultRepository = diagnosisResultRepository;
        this.alertIncidentRepository = alertIncidentRepository;
        this.authService = authService;
    }

    @GetMapping
    public Result<Page<AlertResponse>> list(
            @RequestParam(value = "severity", required = false) String severity,
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "service", required = false) String service,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            Authentication authentication) {
        Long userId = currentUserId(authentication);
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100), Sort.unsorted());
        return Result.ok(alertService.list(userId,
                blankToNull(severity), blankToNull(status), blankToNull(service), pageable));
    }

    @GetMapping("/{id}")
    public Result<Map<String, Object>> detail(@PathVariable Long id, Authentication authentication) {
        Long userId = currentUserId(authentication);
        AlertResponse alert = alertService.getDetail(id, userId);

        Map<String, Object> detail = new HashMap<String, Object>();
        detail.put("alert", alert);

        // 关联 Incident
        Long incidentId = alertIncidentRepository.findIncidentIdByAlertId(id).orElse(null);
        if (incidentId != null) {
            try {
                IncidentDetailResponse incident = incidentService.getDetail(incidentId, userId);
                detail.put("incident", incident);
            } catch (Exception ignored) {
                // 关联 Incident 不存在或无权限：不阻塞告警详情返回
            }
        }

        // 最新诊断：只取当前用户可见的记录（系统自动诊断 OR 本人手动诊断），
        // 不能把其他用户对同一告警的手动诊断结果暴露出来
        List<DiagnosisResult> visible = diagnosisResultRepository
                .findVisibleByAlertIdOrderByCreatedAtDesc(id, userId, PageRequest.of(0, 1));
        if (!visible.isEmpty()) {
            detail.put("latestDiagnosis", DiagnosisResultResponse.from(visible.get(0)));
        }

        return Result.ok(detail);
    }

    @PostMapping("/{id}/ack")
    public Result<AlertResponse> acknowledge(@PathVariable Long id, Authentication authentication) {
        return Result.ok(alertService.acknowledge(id, currentUserId(authentication)));
    }

    @PostMapping("/{id}/resolve")
    public Result<AlertResponse> resolve(@PathVariable Long id, Authentication authentication) {
        return Result.ok(alertService.resolve(id, currentUserId(authentication)));
    }

    @GetMapping("/stats")
    public Result<AlertStatsResponse> stats(Authentication authentication) {
        return Result.ok(alertService.stats(currentUserId(authentication)));
    }

    @PostMapping("/{id}/diagnose")
    public Result<DiagnosisResultResponse> diagnose(@PathVariable Long id, Authentication authentication) {
        return Result.ok(diagnosisService.manualDiagnose(id, currentUserId(authentication)));
    }

    private Long currentUserId(Authentication authentication) {
        return authService.currentUser(authentication.getName()).getId();
    }

    private static String blankToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }
}
