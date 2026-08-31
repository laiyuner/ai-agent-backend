package com.agentforge.agent.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 更新 Agent 请求 DTO。
 *
 * <p>用于 PUT /api/v1/agents/{id} 接口。
 * 所有字段为可选，只有非 null 的字段会被更新（PATCH 语义）。
 *
 * <p>注意：{@code mcpServers} 字段为 null 时表示不更新关联关系；
 * 提供非 null 值（包括空列表）时，会全量替换当前关联（删除旧关联，插入新关联）。
 */
@Data
public class UpdateAgentRequest {

    /** Agent 名称 */
    private String name;

    /** Agent 描述 */
    private String description;

    /** 系统提示词 */
    private String systemPrompt;

    /** LLM 供应商标识（提交时不可为空白；null 表示不更新） */
    @NotBlank(message = "LLM 供应商标识不能为空")
    private String llmProvider;

    /** LLM 模型名（提交时不可为空白；null 表示不更新。路线 B：模型为必填显式配置） */
    @NotBlank(message = "LLM 模型名不能为空")
    private String llmModel;

    /** LLM 调用参数 */
    private Map<String, Object> llmParams;

    /**
     * Agent 执行模式（null 表示不更新）。
     * 取值：react / openai_functions（原生函数调用）。
     */
    @Pattern(regexp = "react|openai_functions", message = "执行模式仅支持 react / openai_functions")
    private String agentType;

    /** 最大重试次数 */
    @Positive(message = "重试次数必须为正数")
    private Integer retryCount;

    /** 重试退避基准毫秒数 */
    @Positive(message = "重试退避毫秒数必须为正数")
    private Long retryBackoffMs;

    /** 单次 LLM 调用超时毫秒数 */
    @Positive(message = "超时毫秒数必须为正数")
    private Integer timeoutMs;

    /** 是否公开 */
    private Boolean isPublic;

    /**
     * MCP 服务器关联列表。
     * 为 null 时不更新关联；非 null 时全量替换关联（空列表表示清除所有关联）。
     */
    private List<AgentMcpRequest> mcpServers;
}
