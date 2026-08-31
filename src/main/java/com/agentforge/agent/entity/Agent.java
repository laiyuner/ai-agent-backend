package com.agentforge.agent.entity;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * Agent 配置实体。
 *
 * <p>对应数据库表 {@code agent}，定义 Agent 的 LLM 参数、系统提示词、重试策略等。
 * 一个 Agent 可关联多个 MCP 服务器（通过 {@code agent_mcp} 关联表），
 * 关联关系由 {@link AgentMcp} 实体单独管理。
 *
 * <p>JSONB 字段处理：
 * <ul>
 *   <li>{@code llmParams}：LLM 调用参数，通过 {@link com.agentforge.common.JsonObjectMapTypeHandler} 映射</li>
 * </ul>
 *
 * <p>权限模型：
 * <ul>
 *   <li>owner_id 标识资源所有者</li>
 *   <li>is_public=TRUE 时对所有用户可见可用（用于共享 Agent 模板）</li>
 * </ul>
 */
@Data
public class Agent {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /** Agent 名称，对应数据库列 {@code name}，非空，同一用户范围内建议唯一 */
    private String name;

    /** Agent 描述，对应数据库列 {@code description}，用于管理界面展示，可空 */
    private String description;

    /**
     * 系统提示词，对应数据库列 {@code system_prompt}，非空。
     * 定义 Agent 的角色、行为规范、输出格式等。
     */
    private String systemPrompt;

    /**
     * LLM 供应商标识，对应数据库列 {@code llm_provider}，非空。
     * 取值如 {@code zhipu} / {@code deepseek} / {@code openai}，
     * 需与 {@code llm_provider_config.provider} 一致。
     */
    private String llmProvider;

    /**
     * LLM 模型名，对应数据库列 {@code llm_model}，非空。
     * 取值如 {@code glm-4-flash} / {@code deepseek-chat}。
     */
    private String llmModel;

    /**
     * LLM 调用参数 JSON，对应数据库列 {@code llm_params}（JSONB），非空，默认 {@code {}}。
     * 通过 {@link com.agentforge.common.JsonObjectMapTypeHandler} 映射为 {@code Map<String, Object>}。
     * <p>常见参数：
     * <ul>
     *   <li>{@code temperature}：采样温度，Double 类型，如 0.7</li>
     *   <li>{@code max_tokens}：最大输出 token 数，Integer 类型，如 2000</li>
     *   <li>{@code top_p}：核采样概率，Double 类型，如 0.9</li>
     * </ul>
     */
    private Map<String, Object> llmParams;

    /**
     * Agent 执行模式，对应数据库列 {@code agent_type}，非空，默认 {@code react}。
     * <ul>
     *   <li>{@code react}：ReAct 文本协议（Thought/Action/Action Input），
     *       适用于不支持 function calling 的模型</li>
     *   <li>{@code openai_functions}：原生函数调用（结构化 tool_call 通道），
     *       长参数工具（如 write_file 的 content）成功率远高于 ReAct</li>
     * </ul>
     * <p>执行时优先级：节点参数覆写 &gt; 本字段 &gt; 默认 react
     * （见 WorkflowExecutorService 构建节点执行请求的逻辑）。
     */
    private String agentType;

    /**
     * LLM 调用失败时的最大重试次数，对应数据库列 {@code retry_count}，非空，默认 3。
     * 采用指数退避策略：backoff * 2^(retry-1)。
     */
    private Integer retryCount;

    /**
     * 重试退避基准毫秒数，对应数据库列 {@code retry_backoff_ms}，非空，默认 1000。
     * 指数退避：第 1 次重试等待 backoff ms，第 2 次等待 backoff*2 ms，依此类推。
     */
    private Long retryBackoffMs;

    /**
     * 单次 LLM 调用超时毫秒数，对应数据库列 {@code timeout_ms}，非空，默认 60000（60秒）。
     */
    private Integer timeoutMs;

    /** 所有者用户 ID，对应数据库列 {@code owner_id}，外键引用 user_account.id */
    private Long ownerId;

    /**
     * 所有者显示名称（非持久化字段）。
     *
     * <p>仅由 Mapper 查询 LEFT JOIN user_account 时填充
     * （COALESCE(display_name, username)），用于列表页展示"创建人"；
     * 未 JOIN 的查询场景为 null。
     */
    private String ownerName;

    /**
     * 是否公开，对应数据库列 {@code is_public}，非空，默认 FALSE。
     * TRUE 时对所有用户可见可用（用于共享 Agent 模板）；
     * FALSE 时仅 owner 可见。
     */
    private Boolean isPublic;

    /** 创建时间，对应数据库列 {@code created_at}，非空 */
    private OffsetDateTime createdAt;

    /** 更新时间，对应数据库列 {@code updated_at}，非空，由触发器自动维护 */
    private OffsetDateTime updatedAt;
}
