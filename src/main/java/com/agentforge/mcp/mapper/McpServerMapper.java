package com.agentforge.mcp.mapper;

import com.agentforge.mcp.entity.McpServer;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * MCP 服务器数据访问接口，对应 {@code mcp_server} 表。
 *
 * <p>提供 MCP 服务器记录的查询、插入、更新、删除和引用计数操作。
 * JSONB 字段（args, env_vars）通过 TypeHandler 自动映射。
 */
public interface McpServerMapper {

    /**
     * 根据主键 ID 查询 MCP 服务器。
     *
     * @param id 主键 ID
     * @return MCP 服务器实体；不存在时返回 null
     */
    McpServer findById(@Param("id") Long id);

    /**
     * 分页查询 MCP 服务器列表，按 owner_id 过滤。
     *
     * <p>注意：mcp_server 表无 is_public 列（与 agent/workflow 不同），
     * 因 env_vars 可能含敏感信息，是 owner 私有资源。
     *
     * @param offset 起始行偏移量（从 0 开始）
     * @param size 每页记录数
     * @param keyword 过滤关键词（按 name 模糊匹配，可为 null）
     * @param ownerId 当前用户 ID（非 ADMIN 时仅查询自己的资源）
     * @param isAdmin 是否为管理员（true 时查询全部，忽略 ownerId 过滤）
     * @return 当前页的 MCP 服务器列表
     */
    List<McpServer> findByPage(@Param("offset") int offset,
                               @Param("size") int size,
                               @Param("keyword") String keyword,
                               @Param("ownerId") Long ownerId,
                               @Param("isAdmin") boolean isAdmin);

    /**
     * 统计满足条件的 MCP 服务器总数，用于分页计算。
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
     * 插入一条 MCP 服务器记录，写入后主键回填到入参对象。
     *
     * @param mcpServer MCP 服务器实体
     * @return 受影响行数（成功为 1）
     */
    int insert(McpServer mcpServer);

    /**
     * 根据主键更新 MCP 服务器记录的可变字段。
     *
     * @param mcpServer MCP 服务器实体（需携带主键和待更新字段）
     * @return 受影响行数（成功为 1）
     */
    int update(McpServer mcpServer);

    /**
     * 根据主键删除 MCP 服务器记录。
     *
     * @param id 主键 ID
     * @return 受影响行数（成功为 1）
     */
    int delete(@Param("id") Long id);

    /**
     * 统计引用了指定 MCP 服务器的 Agent 数量，用于删除前引用检查。
     *
     * @param mcpServerId MCP 服务器 ID
     * @return 引用该 MCP 服务器的 Agent 数量（0 表示无引用，可安全删除）
     */
    int countByAgentId(@Param("mcpServerId") Long mcpServerId);
}
