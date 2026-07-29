package com.agentforge.run.engine;

import lombok.Builder;
import lombok.Data;

import java.util.List;
import java.util.Map;

/**
 * 节点执行请求 DTO。
 *
 * <p>由工作流调度器构建，包含执行单个节点所需的全部信息：
 * Agent 配置（系统提示词、LLM 参数、重试策略）、已聚合的输入上下文、MCP 服务器配置等。
 *
 * <p>字段来源：
 * <ul>
 *   <li>{@code runId}、{@code nodeKey}、{@code agentId}：来自工作流节点配置</li>
 *   <li>{@code systemPrompt}、{@code llmProvider}、{@code llmModel}、{@code llmParams}、
 *       {@code retryCount}、{@code timeoutMs}：来自 Agent 配置（{@code agent} 表）</li>
 *   <li>{@code inputContext}：由 {@link ContextManager} 聚合上游节点输出生成</li>
 *   <li>{@code mcpServers}：来自 Agent 关联的 MCP 服务器配置（Mock 阶段不使用）</li>
 * </ul>
 */
@Data
@Builder
public class NodeExecutionRequest {

    /** 工作流执行 ID，对应 {@code workflow_run.id} */
    private Long runId;

    /** 节点标识，如 {@code researcher} / {@code analyst} */
    private String nodeKey;

    /** 执行的 Agent ID，对应 {@code agent.id} */
    private Long agentId;

    /** 系统提示词，定义 Agent 的角色和行为规范 */
    private String systemPrompt;

    /** LLM 供应商标识，如 {@code zhipu} / {@code deepseek} */
    private String llmProvider;

    /** LLM 模型名，如 {@code glm-4-flash} / {@code deepseek-chat} */
    private String llmModel;

    /** LLM 调用参数，如 {@code {"temperature":0.7,"max_tokens":2000}} */
    private Map<String, Object> llmParams;

    /** 最大重试次数，来自 Agent 配置，默认 3 */
    private int retryCount;

    /** 单次 LLM 调用超时毫秒数，来自 Agent 配置，默认 60000 */
    private int timeoutMs;

    /** 已聚合的输入上下文，包含上游节点输出或工作流初始输入 */
    private String inputContext;

    /** MCP 服务器配置列表（Mock 阶段不使用，预留给后续真实实现） */
    private List<Map<String, Object>> mcpServers;

    /**
     * LLM API Key（由 Java 侧从 llm_provider_config 表解密后填入，
     * 通过 gRPC 传给 Python 侧使用；不写入日志）。
     *
     * <p>仅 grpc 模式使用，mock 模式忽略此字段。
     */
    private String apiKey;

    /**
     * LLM API Base URL（为空时 Python 侧使用 provider 默认值）。
     *
     * <p>仅 grpc 模式使用，mock 模式忽略此字段。
     */
    private String baseUrl;

    /**
     * Agent 执行模式：react / openai_functions。
     *
     * <p>仅 grpc 模式使用，mock 模式忽略此字段。默认 react。
     */
    private String agentType;
}
