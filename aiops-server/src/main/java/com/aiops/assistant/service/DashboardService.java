package com.aiops.assistant.service;

import com.aiops.assistant.dto.DashboardStatsResponse;

public interface DashboardService {

    /**
     * 聚合当前用户的工作台统计数据。
     *
     * @param userId 当前登录用户 ID（来自认证上下文，不接受客户端传入）
     */
    DashboardStatsResponse stats(Long userId);
}
