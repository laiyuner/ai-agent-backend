package com.agentforge.agent.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 创建 Agent 请求 DTO。
 *
 * <p>用于 POST /api/v1/agents 接口。
 * 必须提供 name、systemPrompt、llmProvider、llmModel。
 * mcpServers 为可选的 MCP 服务器关联列表，提供时会在创建 Agent 后建立关联。
 */
@Data
public class CreateAgentRequest {

    /** Agent 名称，必填 */
    @NotBlank(message = "名称不能为空")
    private String name;

    /** Agent 描述，可选 */
    private String description;

    /** 系统提示词，必填，定义 Agent 的角色和行为规范 */
    @NotBlank(message = "系统提示词不能为空")
    private String systemPrompt;

    /** LLM 供应商标识，必填，如 zhipu / deepseek */
    @NotBlank(message = "LLM 供应商标识不能为空")
    private String llmProvider;

    /** LLM 模型名，必填，如 glm-4-flash */
    @NotBlank(message = "LLM 模型名不能为空")
    private String llmModel;

    /**
     * LLM 调用参数，可选，默认 {}。
     * 如 {"temperature":0.7,"max_tokens":2000}
     */
    private Map<String, Object> llmParams;

    /**
     * Agent 执行模式，可选，默认 react。
     * 取值：react / openai_functions（原生函数调用）。
     */
    @Pattern(regexp = "react|openai_functions", message = "执行模式仅支持 react / openai_functions")
    private String agentType;

    /** 最大重试次数，可选，默认 3 */
    @Positive(message = "重试次数必须为正数")
    private Integer retryCount;

    /** 重试退避基准毫秒数，可选，默认 1000 */
    @Positive(message = "重试退避毫秒数必须为正数")
    private Long retryBackoffMs;

    /** 单次 LLM 调用超时毫秒数，可选，默认 60000 */
    @Positive(message = "超时毫秒数必须为正数")
    private Integer timeoutMs;

    /** 是否公开，可选，默认 false */
    private Boolean isPublic;

    /** MCP 服务器关联列表，可选，提供时建立关联 */
    private List<AgentMcpRequest> mcpServers;
}
