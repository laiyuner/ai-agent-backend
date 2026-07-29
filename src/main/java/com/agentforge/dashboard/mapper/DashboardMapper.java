package com.agentforge.dashboard.mapper;

import org.apache.ibatis.annotations.Param;

/**
 * Dashboard 统计数据访问接口。
 *
 * <p>提供工作流、Agent、执行记录的统计查询能力，支持按用户范围过滤。
 *
 * <p>过滤逻辑：
 * <ul>
 *   <li>workflow/agent 表用 {@code owner_id} 过滤（资源所有者）</li>
 *   <li>workflow_run 表用 {@code triggered_by} 过滤（执行触发者）</li>
 *   <li>ADMIN 调用时参数传 null，SQL 中通过 {@code <if>} 判断不加 WHERE 条件，查全部</li>
 * </ul>
 */
public interface DashboardMapper {

    /**
     * 统计工作流数量。
     *
     * @param ownerId 所有者用户 ID（ADMIN 传 null 查全部）
     * @return 工作流总数
     */
    long countWorkflows(@Param("ownerId") Long ownerId);

    /**
     * 统计 Agent 数量。
     *
     * @param ownerId 所有者用户 ID（ADMIN 传 null 查全部）
     * @return Agent 总数
     */
    long countAgents(@Param("ownerId") Long ownerId);

    /**
     * 统计今日工作流执行次数。
     *
     * @param userId 触发者用户 ID（ADMIN 传 null 查全部）
     * @return 今日执行总次数
     */
    long countRunsToday(@Param("userId") Long userId);

    /**
     * 统计今日成功执行次数。
     *
     * @param userId 触发者用户 ID（ADMIN 传 null 查全部）
     * @return 今日成功执行次数
     */
    long countSuccessfulRunsToday(@Param("userId") Long userId);

    /**
     * 统计今日平均执行耗时（毫秒）。
     *
     * <p>仅统计 finished_at 非空且 finished_at - started_at 可计算的记录。
     *
     * @param userId 触发者用户 ID（ADMIN 传 null 查全部）
     * @return 平均耗时毫秒数；无记录时返回 null
     */
    Long avgDurationToday(@Param("userId") Long userId);

    /**
     * 统计今日 token 用量。
     *
     * @param userId 触发者用户 ID（ADMIN 传 null 查全部）
     * @return 今日 total_tokens 之和；无记录时返回 null
     */
    Long sumTokensToday(@Param("userId") Long userId);
}
