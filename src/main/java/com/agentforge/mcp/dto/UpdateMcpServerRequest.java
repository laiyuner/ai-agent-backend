package com.agentforge.mcp.dto;

import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 更新 MCP 服务器请求 DTO。
 *
 * <p>用于 PUT /api/v1/mcp-servers/{id} 接口。
 * 所有字段为可选，只有非 null 的字段会被更新。
 *
 * <p>注意：更新 transportType 时，必须同时提供对应的 command（stdio）或 url（sse）。
 */
@Data
public class UpdateMcpServerRequest {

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

    /** 环境变量键值对 */
    private Map<String, String> envVars;

    /** sse 传输时的服务器 URL */
    private String url;

    /** 是否启用 */
    private Boolean enabled;
}
