package com.agentforge.agent.entity;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Agent 与 MCP 服务器关联实体。
 *
 * <p>对应数据库表 {@code agent_mcp}，表示 Agent 与 MCP 服务器的多对多关系。
 * 一个 Agent 可关联多个 MCP 服务器，一个 MCP 服务器可被多个 Agent 关联。
 *
 * <p>JSONB 字段处理：
 * <ul>
 *   <li>{@code enabledTools}：启用的工具名列表，通过 {@link com.agentforge.common.JsonStringListTypeHandler} 映射</li>
 * </ul>
 *
 * <p>删除级联：删除 Agent 时级联删除关联记录（ON DELETE CASCADE），
 * 删除 MCP 服务器时也级联删除关联记录。
 */
@Data
public class AgentMcp {

    /** Agent ID，联合主键的一部分，外键引用 agent.id，删除时级联 */
    private Long agentId;

    /** MCP 服务器 ID，联合主键的一部分，外键引用 mcp_server.id，删除时级联 */
    private Long mcpServerId;

    /**
     * 启用的工具名列表 JSON 数组，对应数据库列 {@code enabled_tools}（JSONB），非空，默认 {@code []}。
     * 通过 {@link com.agentforge.common.JsonStringListTypeHandler} 映射为 {@code List<String>}。
     * <p>空数组表示启用该 MCP 服务器的全部工具；
     * 非空数组表示仅启用列出的工具（白名单模式）。
     */
    private List<String> enabledTools;

    /** 关联创建时间，对应数据库列 {@code created_at}，非空 */
    private OffsetDateTime createdAt;

    /**
     * MCP 服务器名称（联表查询填充，不持久化到 agent_mcp 表）。
     * <p>由 AgentMcpMapper.findByAgentId 通过 INNER JOIN mcp_server 填充，
     * 便于 Service 层直接转换为 DTO，避免额外查询。
     */
    private String mcpServerName;
}
