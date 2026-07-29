package com.agentforge.mcp.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 创建 MCP 服务器请求 DTO。
 *
 * <p>用于 POST /api/v1/mcp-servers 接口。
 * 必须提供 name 和 transportType，其他字段根据传输类型按需提供。
 *
 * <p>传输类型校验规则（在 Service 层校验）：
 * <ul>
 *   <li>{@code stdio}：必须提供 command</li>
 *   <li>{@code sse}：必须提供 url</li>
 * </ul>
 */
@Data
public class CreateMcpServerRequest {

    /** MCP 服务器名称，必填 */
    @NotBlank(message = "名称不能为空")
    private String name;

    /** MCP 服务器描述，可选 */
    private String description;

    /**
     * 传输类型，必填，取值 {@code stdio} 或 {@code sse}。
     */
    @NotBlank(message = "传输类型不能为空")
    @Pattern(regexp = "^(stdio|sse)$", message = "传输类型必须为 stdio 或 sse")
    private String transportType;

    /** stdio 传输时的启动命令，如 npx / python */
    private String command;

    /** stdio 传输时的命令参数列表 */
    private List<String> args;

    /** 环境变量键值对 */
    private Map<String, String> envVars;

    /** sse 传输时的服务器 URL */
    private String url;

    /** 是否启用，默认 true */
    private Boolean enabled;
}
