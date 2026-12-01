package com.aiops.assistant.controller;

import com.aiops.assistant.common.Result;
import com.aiops.assistant.dto.IncidentDetailResponse;
import com.aiops.assistant.dto.IncidentResponse;
import com.aiops.assistant.service.AuthService;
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

/**
 * Incident 查询与运维操作。JWT 鉴权。
 */
@RestController
@RequestMapping("/api/incidents")
public class IncidentsController {

    private final IncidentService incidentService;
    private final AuthService authService;

    public IncidentsController(IncidentService incidentService, AuthService authService) {
        this.incidentService = incidentService;
        this.authService = authService;
    }

    @GetMapping
    public Result<Page<IncidentResponse>> list(
            @RequestParam(value = "status", required = false) String status,
            @RequestParam(value = "page", defaultValue = "0") int page,
            @RequestParam(value = "size", defaultValue = "20") int size,
            Authentication authentication) {
        Long userId = currentUserId(authentication);
        Pageable pageable = PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 100), Sort.unsorted());
        return Result.ok(incidentService.list(userId, blankToNull(status), pageable));
    }

    @GetMapping("/{id}")
    public Result<IncidentDetailResponse> detail(@PathVariable Long id, Authentication authentication) {
        return Result.ok(incidentService.getDetail(id, currentUserId(authentication)));
    }

    @PostMapping("/{id}/ack")
    public Result<IncidentResponse> acknowledge(@PathVariable Long id, Authentication authentication) {
        return Result.ok(incidentService.acknowledge(id, currentUserId(authentication)));
    }

    @PostMapping("/{id}/resolve")
    public Result<IncidentResponse> resolve(@PathVariable Long id, Authentication authentication) {
        return Result.ok(incidentService.resolve(id, currentUserId(authentication)));
    }

    private Long currentUserId(Authentication authentication) {
        return authService.currentUser(authentication.getName()).getId();
    }

    private static String blankToNull(String s) {
        return StringUtils.hasText(s) ? s.trim() : null;
    }
}
