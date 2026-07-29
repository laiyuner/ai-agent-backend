package com.agentforge.mcp.entity;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * MCP 服务器配置实体。
 *
 * <p>对应数据库表 {@code mcp_server}，定义外部工具服务的连接方式。
 * 支持两种传输类型：
 * <ul>
 *   <li>{@code stdio}：通过子进程通信（需提供 command 和 args）</li>
 *   <li>{@code sse}：通过 HTTP 流通信（需提供 url）</li>
 * </ul>
 *
 * <p>JSONB 字段处理：
 * <ul>
 *   <li>{@code args}：命令参数数组，通过 {@link com.agentforge.common.JsonStringListTypeHandler} 映射</li>
 *   <li>{@code envVars}：环境变量，通过 {@link com.agentforge.common.JsonStringMapTypeHandler} 映射</li>
 * </ul>
 */
@Data
public class McpServer {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /** MCP 服务器名称，对应数据库列 {@code name}，非空，同一用户范围内建议唯一 */
    private String name;

    /** MCP 服务器描述，对应数据库列 {@code description}，可空 */
    private String description;

    /**
     * 传输类型，对应数据库列 {@code transport_type}，非空。
     * 取值：{@code stdio}（子进程）或 {@code sse}（HTTP 流）。
     * CHECK 约束：stdio 时 command 不能为空，sse 时 url 不能为空。
     */
    private String transportType;

    /** stdio 传输时的启动命令，如 {@code npx} / {@code python}，对应数据库列 {@code command} */
    private String command;

    /**
     * stdio 传输时的命令参数 JSON 数组，如 {@code ["-y","@mcp/server-brave-search"]}。
     * 对应数据库列 {@code args}（JSONB），通过 TypeHandler 映射为 {@code List<String>}。
     */
    private List<String> args;

    /**
     * 环境变量 JSON 对象，如 {@code {"API_KEY":"xxx"}}。
     * 对应数据库列 {@code env_vars}（JSONB），通过 TypeHandler 映射为 {@code Map<String, String>}。
     * <p>注意：敏感值应加密存储，Phase 2 暂以明文存储，后续可加密。
     */
    private Map<String, String> envVars;

    /** sse 传输时的服务器 URL，对应数据库列 {@code url} */
    private String url;

    /** 是否启用，对应数据库列 {@code enabled}，非空，默认 TRUE */
    private Boolean enabled;

    /** 所有者用户 ID，对应数据库列 {@code owner_id}，外键引用 user_account.id */
    private Long ownerId;

    /** 创建时间，对应数据库列 {@code created_at}，非空 */
    private OffsetDateTime createdAt;

    /** 更新时间，对应数据库列 {@code updated_at}，非空，由触发器自动维护 */
    private OffsetDateTime updatedAt;
}
