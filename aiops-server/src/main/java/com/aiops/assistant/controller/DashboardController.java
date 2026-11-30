package com.aiops.assistant.controller;

import com.aiops.assistant.common.Result;
import com.aiops.assistant.dto.DashboardStatsResponse;
import com.aiops.assistant.service.AuthService;
import com.aiops.assistant.service.DashboardService;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 工作台聚合统计接口：要求登录，用户身份只从 JWT 认证上下文获取。
 */
@RestController
@RequestMapping("/api/dashboard")
public class DashboardController {

    private final DashboardService dashboardService;
    private final AuthService authService;

    public DashboardController(DashboardService dashboardService, AuthService authService) {
        this.dashboardService = dashboardService;
        this.authService = authService;
    }

    @GetMapping("/stats")
    public Result<DashboardStatsResponse> stats(Authentication authentication) {
        return Result.ok(dashboardService.stats(currentUserId(authentication)));
    }

    private Long currentUserId(Authentication authentication) {
        return authService.currentUser(authentication.getName()).getId();
    }
}
