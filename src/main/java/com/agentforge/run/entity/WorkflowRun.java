package com.agentforge.run.entity;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * 工作流执行记录实体。
 *
 * <p>对应数据库表 {@code workflow_run}，每次执行工作流时追加一条记录。
 * 与 {@link Workflow} 配置表不同，本表为追加型历史记录，不维护 updated_at，
 * started_at / finished_at 由应用层在状态流转时显式更新。
 *
 * <p>状态机：
 * <ul>
 *   <li>{@code PENDING}：待执行，记录已创建但尚未开始调度</li>
 *   <li>{@code RUNNING}：执行中，已开始调度节点</li>
 *   <li>{@code SUCCESS}：成功，所有终末节点均已成功完成</li>
 *   <li>{@code FAILED}：失败，某节点失败且无重试余地</li>
 *   <li>{@code TERMINATED}：已终止，用户主动中止执行</li>
 * </ul>
 *
 * <p>JSONB 字段处理：
 * <ul>
 *   <li>{@code workflowSnapshot}：执行时的工作流 DAG 快照，通过
 *       {@link com.agentforge.common.JsonObjectMapTypeHandler} 映射为 {@code Map<String, Object>}，
 *       含节点 / 边 / Agent 配置，确保历史可追溯</li>
 * </ul>
 *
 * <p>关联关系：
 * <ul>
 *   <li>{@code workflowId} 外键引用 {@code workflow.id}，不级联删除（保留历史）</li>
 *   <li>{@code triggeredBy} 外键引用 {@code user_account.id}</li>
 *   <li>下属 {@link NodeRun} 通过 {@code workflowRunId} 关联，删除本记录时级联删除</li>
 * </ul>
 */
@Data
public class WorkflowRun {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /** 工作流 ID，对应数据库列 {@code workflow_id}，非空，外键引用 workflow.id */
    private Long workflowId;

    /**
     * 执行时的工作流 DAG 快照，对应数据库列 {@code workflow_snapshot}（JSONB），非空。
     * 通过 {@link com.agentforge.common.JsonObjectMapTypeHandler} 映射为 {@code Map<String, Object>}，
     * 含节点 / 边 / Agent 配置，确保历史可追溯。
     */
    private Map<String, Object> workflowSnapshot;

    /**
     * 执行状态，对应数据库列 {@code status}，非空，默认 PENDING。
     * CHECK 约束：取值必须为 PENDING / RUNNING / SUCCESS / FAILED / TERMINATED。
     */
    private String status;

    /** 工作流输入文本，对应数据库列 {@code input}，用户触发时提交的原始输入，可空 */
    private String input;

    /** 工作流最终输出文本，对应数据库列 {@code output}（终末节点的输出），可空 */
    private String output;

    /**
     * 本次执行累计消耗的 token 总数，对应数据库列 {@code total_tokens}，非空，默认 0。
     * 所有节点 token 用量之和。
     */
    private Integer totalTokens;

    /**
     * 执行开始时间，对应数据库列 {@code started_at}（TIMESTAMPTZ），非空。
     * 由应用层在进入 RUNNING 时写入。
     */
    private OffsetDateTime startedAt;

    /**
     * 执行结束时间，对应数据库列 {@code finished_at}（TIMESTAMPTZ），可空。
     * 由应用层在进入终态（SUCCESS/FAILED/TERMINATED）时写入。
     */
    private OffsetDateTime finishedAt;

    /** 失败或终止时的错误信息，对应数据库列 {@code error_msg}，便于排障，可空 */
    private String errorMsg;

    /** 触发执行的用户 ID，对应数据库列 {@code triggered_by}，非空，外键引用 user_account.id */
    private Long triggeredBy;

    /** 记录创建时间，对应数据库列 {@code created_at}（TIMESTAMPTZ），非空 */
    private OffsetDateTime createdAt;
}
