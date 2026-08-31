package com.agentforge.agent.dto;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;

/**
 * Agent 响应 DTO。
 *
 * <p>用于 API 响应，包含 Agent 的完整配置信息和关联的 MCP 服务器列表。
 */
@Data
public class AgentResponse {

    /** 主键 ID */
    private Long id;

    /** Agent 名称 */
    private String name;

    /** Agent 描述 */
    private String description;

    /** 系统提示词 */
    private String systemPrompt;

    /** LLM 供应商标识 */
    private String llmProvider;

    /** LLM 模型名 */
    private String llmModel;

    /** LLM 调用参数 */
    private Map<String, Object> llmParams;

    /**
     * Agent 执行模式：react / openai_functions。
     * 供前端抽屉回显"推理架构类型"下拉框。
     */
    private String agentType;

    /** 最大重试次数 */
    private Integer retryCount;

    /** 重试退避基准毫秒数 */
    private Long retryBackoffMs;

    /** 单次 LLM 调用超时毫秒数 */
    private Integer timeoutMs;

    /** 所有者用户 ID */
    private Long ownerId;

    /**
     * 所有者显示名称（COALESCE(display_name, username)）。
     *
     * <p>由 Mapper LEFT JOIN user_account 填充，用于前端列表页
     * 展示"创建人"，避免前端只能拿到 ownerId 数字。
     */
    private String ownerName;

    /** 是否公开 */
    private Boolean isPublic;

    /** 创建时间 */
    private OffsetDateTime createdAt;

    /** 更新时间 */
    private OffsetDateTime updatedAt;

    /** 关联的 MCP 服务器列表 */
    private List<AgentMcpResponse> mcpServers;
}
