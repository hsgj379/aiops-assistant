package com.aiops.assistant.controller;

import com.aiops.assistant.common.Result;
import com.aiops.assistant.dto.DiagnosisResultResponse;
import com.aiops.assistant.service.AuthService;
import com.aiops.assistant.service.DiagnosisService;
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

/**
 * 诊断历史查询与手动重试。
 */
@RestController
@RequestMapping("/api/diagnoses")
public class DiagnosesController {

    private final DiagnosisService diagnosisService;
    private final AuthService authService;

    public DiagnosesController(DiagnosisService diagnosisService, AuthService authService) {
        this.diagnosisService = diagnosisService;
        this.authService = authService;
    }

    @GetMapping
    public Result<Page<DiagnosisResultResponse>> list(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            Authentication authentication) {
        Long userId = currentUserId(authentication);
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100), Sort.unsorted());
        return Result.ok(diagnosisService.history(userId, blankToNull(status), pageable));
    }

    @PostMapping("/alert/{alertId}/retry")
    public Result<DiagnosisResultResponse> manualDiagnose(
            @PathVariable Long alertId,
            Authentication authentication) {
        return Result.ok(diagnosisService.manualDiagnose(alertId, currentUserId(authentication)));
    }

    private Long currentUserId(Authentication authentication) {
        return authService.currentUser(authentication.getName()).getId();
    }

    private static String blankToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }
}
