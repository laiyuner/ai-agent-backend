package com.agentforge.agent.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import lombok.Data;

import java.util.List;

/**
 * Agent 与 MCP 服务器关联请求 DTO。
 *
 * <p>用于 CreateAgentRequest.mcpServers 和 UpdateAgentRequest.mcpServers 字段，
 * 表示 Agent 与某个 MCP 服务器的关联关系及启用的工具白名单。
 */
@Data
public class AgentMcpRequest {

    /** MCP 服务器 ID，必填 */
    @NotNull(message = "MCP 服务器 ID 不能为空")
    @Positive(message = "MCP 服务器 ID 必须为正数")
    private Long mcpServerId;

    /**
     * 启用的工具名列表，可选。
     * 为 null 或空数组时表示启用该 MCP 服务器的全部工具；
     * 非空时仅启用列出的工具（白名单模式）。
     */
    private List<String> enabledTools;
}
