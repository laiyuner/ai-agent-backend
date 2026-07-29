package com.agentforge.agent.mapper;

import com.agentforge.agent.entity.AgentMcp;
import org.apache.ibatis.annotations.Param;

import java.util.List;

/**
 * Agent 与 MCP 服务器关联数据访问接口，对应 {@code agent_mcp} 表。
 *
 * <p>提供 Agent-MCP 关联记录的查询、插入、删除操作。
 * JSONB 字段（enabled_tools）通过 TypeHandler 自动映射。
 */
public interface AgentMcpMapper {

    /**
     * 根据 Agent ID 查询所有 MCP 关联记录，联表填充 MCP 服务器名称。
     *
     * @param agentId Agent ID
     * @return 关联列表（包含 mcpServerName 字段），无关联时返回空列表
     */
    List<AgentMcp> findByAgentId(@Param("agentId") Long agentId);

    /**
     * 批量插入 Agent-MCP 关联记录。
     *
     * @param agentId Agent ID
     * @param associations 关联列表（enabledTools 字段会被序列化为 JSONB）
     * @return 受影响行数
     */
    int batchInsert(@Param("agentId") Long agentId,
                    @Param("list") List<AgentMcp> associations);

    /**
     * 根据 Agent ID 删除所有关联记录（用于全量替换关联）。
     *
     * @param agentId Agent ID
     * @return 受影响行数
     */
    int deleteByAgentId(@Param("agentId") Long agentId);

    /**
     * 统计引用了指定 MCP 服务器的 Agent 数量，用于 MCP 删除前引用检查。
     *
     * @param mcpServerId MCP 服务器 ID
     * @return 引用该 MCP 服务器的 Agent 数量
     */
    int countByMcpServerId(@Param("mcpServerId") Long mcpServerId);
}
