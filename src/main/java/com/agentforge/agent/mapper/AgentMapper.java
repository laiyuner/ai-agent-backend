package com.agentforge.agent.mapper;

import com.agentforge.agent.entity.Agent;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * Agent 数据访问接口，对应 {@code agent} 表。
 *
 * <p>提供 Agent 记录的查询、插入、更新、删除操作。
 * JSONB 字段（llm_params）通过 TypeHandler 自动映射。
 */
public interface AgentMapper {

    /**
     * 根据主键 ID 查询 Agent。
     *
     * @param id 主键 ID
     * @return Agent 实体；不存在时返回 null
     */
    Agent findById(@Param("id") Long id);

    /**
     * 分页查询 Agent 列表，按 owner_id 或 is_public 过滤。
     *
     * @param offset 起始行偏移量（从 0 开始）
     * @param size 每页记录数
     * @param keyword 过滤关键词（按 name 模糊匹配，可为 null）
     * @param ownerId 当前用户 ID（非 ADMIN 时查询自己的 + 公开的资源）
     * @param isAdmin 是否为管理员（true 时查询全部，忽略 ownerId 过滤）
     * @return 当前页的 Agent 列表
     */
    List<Agent> findByPage(@Param("offset") int offset,
                           @Param("size") int size,
                           @Param("keyword") String keyword,
                           @Param("ownerId") Long ownerId,
                           @Param("isAdmin") boolean isAdmin);

    /**
     * 统计满足条件的 Agent 总数，用于分页计算。
     *
     * @param keyword 过滤关键词（可为 null）
     * @param ownerId 当前用户 ID
     * @param isAdmin 是否为管理员
     * @return 记录总数
     */
    long count(@Param("keyword") String keyword,
               @Param("ownerId") Long ownerId,
               @Param("isAdmin") boolean isAdmin);

    /**
     * 插入一条 Agent 记录，写入后主键回填到入参对象。
     *
     * @param agent Agent 实体
     * @return 受影响行数（成功为 1）
     */
    int insert(Agent agent);

    /**
     * 根据主键更新 Agent 记录的可变字段。
     *
     * @param agent Agent 实体（需携带主键和待更新字段）
     * @return 受影响行数（成功为 1）
     */
    int update(Agent agent);

    /**
     * 根据主键删除 Agent 记录。
     * 关联表 agent_mcp 通过 ON DELETE CASCADE 自动级联删除。
     *
     * @param id 主键 ID
     * @return 受影响行数（成功为 1）
     */
    int delete(@Param("id") Long id);

    /**
     * 统计引用了指定 Agent 的工作流节点数量，用于删除前引用检查。
     *
     * @param agentId Agent ID
     * @return 引用该 Agent 的工作流节点数量（0 表示无引用，可安全删除）
     */
    int countByWorkflowNode(@Param("agentId") Long agentId);

    /**
     * 统计使用指定 LLM 供应商的 Agent 数量，用于删除供应商配置前的引用检查。
     *
     * <p>删除供应商配置会使引用它的 Agent 执行时 fail-fast（Key 缺失），
     * 因此删除前必须确认无 Agent 引用。
     *
     * @param provider LLM 供应商标识（如 zhipu / deepseek / 自定义 provider）
     * @return 使用该供应商的 Agent 数量（0 表示无引用，可安全删除）
     */
    int countByLlmProvider(@Param("provider") String provider);
}
