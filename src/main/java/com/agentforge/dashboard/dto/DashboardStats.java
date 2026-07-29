package com.agentforge.dashboard.dto;

import lombok.Data;

/**
 * Dashboard 概览统计数据 DTO。
 *
 * <p>对应接口：{@code GET /api/v1/dashboard/stats}
 *
 * <p>不同角色看到不同范围的数据：
 * <ul>
 *   <li>ADMIN：全平台数据</li>
 *   <li>DEVELOPER/VIEWER：仅自己的资源数据</li>
 * </ul>
 *
 * <p>字段含义参见设计文档 7.1.9。
 */
@Data
public class DashboardStats {

    /** 工作流总数（ADMIN 查全部，其他查自己 owner_id 的） */
    private long workflowCount;

    /** Agent 总数（ADMIN 查全部，其他查自己 owner_id 的） */
    private long agentCount;

    /** 今日执行次数（ADMIN 查全部，其他查自己 triggered_by 的） */
    private long runCountToday;

    /** 成功率（0.0~1.0，无执行记录时为 0.0） */
    private double successRate;

    /** 平均耗时（毫秒，仅统计已完成的执行，无记录时为 0） */
    private long avgDurationMs;

    /** 今日 token 用量（所有执行的 total_tokens 之和） */
    private long tokenUsageToday;
}
