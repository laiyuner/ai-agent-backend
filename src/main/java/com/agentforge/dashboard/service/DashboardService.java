package com.agentforge.dashboard.service;

import com.agentforge.dashboard.dto.DashboardStats;
import com.agentforge.dashboard.mapper.DashboardMapper;
import com.agentforge.security.PermissionChecker;
import org.springframework.stereotype.Service;

/**
 * Dashboard 统计服务。
 *
 * <p>根据当前登录用户的角色返回不同范围的统计数据：
 * <ul>
 *   <li>ADMIN：全平台数据（ownerId/userId 传 null，SQL 不加 WHERE 条件）</li>
 *   <li>DEVELOPER/VIEWER：仅自己的数据（传当前用户 ID）</li>
 * </ul>
 *
 * <p>统计维度：
 * <ul>
 *   <li>资源数量：workflow/agent 表按 owner_id 过滤</li>
 *   <li>执行统计：workflow_run 表按 triggered_by 过滤，仅统计今日（created_at >= CURRENT_DATE）</li>
 *   <li>成功率：成功执行数 / 总执行数（除零保护，无记录时返回 0.0）</li>
 *   <li>平均耗时：AVG(finished_at - started_at)，仅统计已完成的执行</li>
 *   <li>Token 用量：SUM(total_tokens)</li>
 * </ul>
 */
@Service
public class DashboardService {

    private final DashboardMapper dashboardMapper;
    private final PermissionChecker permissionChecker;

    /**
     * 构造器注入。
     *
     * @param dashboardMapper   统计数据访问接口
     * @param permissionChecker 权限校验器（用于判断角色和获取当前用户 ID）
     */
    public DashboardService(DashboardMapper dashboardMapper, PermissionChecker permissionChecker) {
        this.dashboardMapper = dashboardMapper;
        this.permissionChecker = permissionChecker;
    }

    /**
     * 获取 Dashboard 概览统计。
     *
     * <p>根据当前用户角色自动决定数据范围：
     * ADMIN 查全平台，DEVELOPER/VIEWER 查自己的资源。
     *
     * @return 统计数据 DTO
     */
    public DashboardStats getStats() {
        boolean isAdmin = permissionChecker.isAdmin();
        Long ownerId = isAdmin ? null : permissionChecker.getCurrentUserId();
        Long userId = isAdmin ? null : permissionChecker.getCurrentUserId();

        DashboardStats stats = new DashboardStats();

        // 资源数量（按 owner_id 过滤）
        stats.setWorkflowCount(dashboardMapper.countWorkflows(ownerId));
        stats.setAgentCount(dashboardMapper.countAgents(ownerId));

        // 今日执行统计（按 triggered_by 过滤）
        long runCountToday = dashboardMapper.countRunsToday(userId);
        long successfulRunsToday = dashboardMapper.countSuccessfulRunsToday(userId);
        stats.setRunCountToday(runCountToday);

        // 成功率（除零保护）
        if (runCountToday > 0) {
            stats.setSuccessRate((double) successfulRunsToday / runCountToday);
        } else {
            stats.setSuccessRate(0.0);
        }

        // 平均耗时（null 时返回 0）
        Long avgDuration = dashboardMapper.avgDurationToday(userId);
        stats.setAvgDurationMs(avgDuration != null ? avgDuration : 0L);

        // Token 用量
        Long tokenUsage = dashboardMapper.sumTokensToday(userId);
        stats.setTokenUsageToday(tokenUsage != null ? tokenUsage : 0L);

        return stats;
    }
}
