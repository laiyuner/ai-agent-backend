package com.agentforge.mcp.dto;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * MCP 服务器响应 DTO。
 *
 * <p>用于 API 响应，包含 MCP 服务器的完整配置信息。
 * envVars 字段返回键名和值，接口层通过权限码控制访问（mcp_server:read）。
 */
@Data
public class McpServerResponse {

    /** 主键 ID */
    private Long id;

    /** MCP 服务器名称 */
    private String name;

    /** MCP 服务器描述 */
    private String description;

    /** 传输类型：stdio 或 sse */
    private String transportType;

    /** stdio 传输时的启动命令 */
    private String command;

    /** stdio 传输时的命令参数列表 */
    private List<String> args;

    /**
     * 环境变量键值对。
     * <p>注意：可能包含敏感值（如 API Key），接口层应通过权限控制访问。
     */
    private Map<String, String> envVars;

    /** sse 传输时的服务器 URL */
    private String url;

    /** 是否启用 */
    private Boolean enabled;

    /** 所有者用户 ID */
    private Long ownerId;

    /** 创建时间 */
    private OffsetDateTime createdAt;

    /** 更新时间 */
    private OffsetDateTime updatedAt;
}
