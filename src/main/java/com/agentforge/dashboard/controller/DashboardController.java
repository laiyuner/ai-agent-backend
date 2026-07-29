package com.agentforge.dashboard.controller;

import com.agentforge.common.ApiResponse;
import com.agentforge.dashboard.dto.DashboardStats;
import com.agentforge.dashboard.service.DashboardService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Dashboard 统计 API，对应 /api/v1/dashboard 端点。
 *
 * <p>提供平台概览统计数据，不同角色看到不同范围的数据：
 * <ul>
 *   <li>ADMIN：全平台数据</li>
 *   <li>DEVELOPER/VIEWER：仅自己的资源数据</li>
 * </ul>
 *
 * <p>对应设计文档 7.1.9。
 */
@RestController
@RequestMapping("/api/v1/dashboard")
public class DashboardController {

    private final DashboardService dashboardService;

    /**
     * 构造器注入。
     *
     * @param dashboardService Dashboard 统计服务
     */
    public DashboardController(DashboardService dashboardService) {
        this.dashboardService = dashboardService;
    }

    /**
     * 获取概览统计，需要登录（已认证即可访问，无特殊权限码要求）。
     *
     * <p>返回数据范围由当前用户角色决定：
     * ADMIN 看全平台，DEVELOPER/VIEWER 看自己的资源。
     *
     * @return 统计数据 DTO
     */
    @GetMapping("/stats")
    public ApiResponse<DashboardStats> getStats() {
        return ApiResponse.success(dashboardService.getStats());
    }
}
