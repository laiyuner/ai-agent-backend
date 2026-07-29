package com.agentforge.run.entity;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * 节点执行记录实体。
 *
 * <p>对应数据库表 {@code node_run}，记录工作流中每个节点的单次执行情况。
 * 本表为追加型历史记录，不维护 updated_at，
 * started_at / finished_at 由应用层在状态流转时显式更新。
 *
 * <p>状态机：
 * <ul>
 *   <li>{@code PENDING}：待执行</li>
 *   <li>{@code RUNNING}：执行中</li>
 *   <li>{@code SUCCESS}：成功</li>
 *   <li>{@code FAILED}：失败</li>
 *   <li>{@code RETRYING}：重试中，retryCount 递增</li>
 *   <li>{@code SKIPPED}：跳过（条件分支未命中）</li>
 *   <li>{@code TERMINATED}：已终止</li>
 * </ul>
 *
 * <p>JSONB 字段处理（均通过 {@link com.agentforge.common.JsonObjectMapTypeHandler} 映射）：
 * <ul>
 *   <li>{@code inputContext}：节点输入上下文，含上游节点输出聚合 / 模板渲染结果</li>
 *   <li>{@code tokensUsed}：token 用量明细，如 {@code {"prompt_tokens":100,"completion_tokens":200,"total_tokens":300}}</li>
 *   <li>{@code toolCalls}：工具调用记录，每次调用含工具名 / 入参 / 出参 / 耗时等字段</li>
 * </ul>
 *
 * <p>关联关系：
 * <ul>
 *   <li>{@code workflowRunId} 外键引用 {@code workflow_run.id}，ON DELETE CASCADE 级联删除</li>
 *   <li>{@code agentId} 外键引用 {@code agent.id}，可为空（如条件分支节点）</li>
 * </ul>
 */
@Data
public class NodeRun {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /** 所属工作流执行记录 ID，对应数据库列 {@code workflow_run_id}，非空，外键引用 workflow_run.id */
    private Long workflowRunId;

    /**
     * 节点标识，对应数据库列 {@code node_key}，非空。
     * 对应该次执行工作流快照中的 node_key，如 {@code researcher} / {@code analyst}。
     */
    private String nodeKey;

    /**
     * 执行的 Agent ID，对应数据库列 {@code agent_id}，可空。
     * 外键引用 agent.id，条件分支节点可为 null。
     */
    private Long agentId;

    /**
     * 执行状态，对应数据库列 {@code status}，非空，默认 PENDING。
     * CHECK 约束：取值必须为 PENDING / RUNNING / SUCCESS / FAILED / RETRYING / SKIPPED / TERMINATED。
     */
    private String status;

    /**
     * 节点输入上下文 JSON，对应数据库列 {@code input_context}（JSONB），可空。
     * 通过 {@link com.agentforge.common.JsonObjectMapTypeHandler} 映射为 {@code Map<String, Object>}，
     * 含上游节点输出聚合 / 模板渲染结果。
     */
    private Map<String, Object> inputContext;

    /** 节点输出文本，对应数据库列 {@code output}（Agent 的最终回复或条件分支的判断结果），可空 */
    private String output;

    /**
     * 本次节点执行的 token 用量明细，对应数据库列 {@code tokens_used}（JSONB），可空。
     * 通过 {@link com.agentforge.common.JsonObjectMapTypeHandler} 映射为 {@code Map<String, Object>}，
     * 如 {@code {"prompt_tokens":100,"completion_tokens":200,"total_tokens":300}}。
     */
    private Map<String, Object> tokensUsed;

    /**
     * 工具调用记录，对应数据库列 {@code tool_calls}（JSONB），可空。
     * 通过 {@link com.agentforge.common.JsonObjectMapTypeHandler} 映射为 {@code Map<String, Object>}，
     * 每次调用含工具名 / 入参 / 出参 / 耗时等字段。
     */
    private Map<String, Object> toolCalls;

    /**
     * 已重试次数，对应数据库列 {@code retry_count}，非空，默认 0。
     * 从 0 开始，每次进入 RETRYING 时递增。
     */
    private Integer retryCount;

    /**
     * 节点执行开始时间，对应数据库列 {@code started_at}（TIMESTAMPTZ），可空。
     * 由应用层在进入 RUNNING 时写入。
     */
    private OffsetDateTime startedAt;

    /**
     * 节点执行结束时间，对应数据库列 {@code finished_at}（TIMESTAMPTZ），可空。
     * 由应用层在进入终态时写入。
     */
    private OffsetDateTime finishedAt;

    /** 失败或终止时的错误信息，对应数据库列 {@code error_msg}，便于排障，可空 */
    private String errorMsg;

    /** 记录创建时间，对应数据库列 {@code created_at}（TIMESTAMPTZ），非空 */
    private OffsetDateTime createdAt;
}
