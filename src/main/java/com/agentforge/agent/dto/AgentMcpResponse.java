package com.agentforge.agent.dto;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * Agent 与 MCP 服务器关联响应 DTO。
 *
 * <p>用于 AgentResponse.mcpServers 列表元素，
 * 包含 MCP 服务器基本信息和启用的工具白名单。
 */
@Data
public class AgentMcpResponse {

    /** MCP 服务器 ID */
    private Long mcpServerId;

    /** MCP 服务器名称（联表查询填充，便于前端展示） */
    private String mcpServerName;

    /**
     * 启用的工具名列表。
     * 空列表表示启用该 MCP 服务器的全部工具；
     * 非空列表表示仅启用列出的工具。
     */
    private List<String> enabledTools;

    /** 关联创建时间 */
    private OffsetDateTime createdAt;
}
