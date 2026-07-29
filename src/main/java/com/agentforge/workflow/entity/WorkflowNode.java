package com.agentforge.workflow.entity;

import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 工作流节点实体。
 *
 * <p>对应数据库表 {@code workflow_node}，每个节点对应一个 Agent 执行步骤。
 * 节点通过 {@code nodeKey} 在同一工作流内唯一标识。
 *
 * <p>上下文聚合策略（{@code inputStrategy}）：
 * <ul>
 *   <li>{@code ALL}：聚合所有上游节点的输出作为输入</li>
 *   <li>{@code LATEST}：仅取最近一个上游节点的输出</li>
 *   <li>{@code CUSTOM}：使用 {@code inputTemplate} 自定义模板组装输入</li>
 * </ul>
 *
 * <p>条件分支：{@code condition} 字段用于条件分支节点，
 * 当条件表达式求值为 false 时，跳过该节点的下游分支。
 */
@Data
public class WorkflowNode {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /** 工作流 ID，对应数据库列 {@code workflow_id}，外键引用 workflow.id，删除时级联 */
    private Long workflowId;

    /**
     * 节点唯一标识，对应数据库列 {@code node_key}，非空。
     * 在同一工作流内唯一，如 {@code researcher} / {@code analyst} / {@code writer}。
     * UNIQUE 约束：(workflow_id, node_key)。
     */
    private String nodeKey;

    /**
     * 关联的 Agent ID，对应数据库列 {@code agent_id}，外键引用 agent.id。
     * 可为空（如条件分支节点不执行 LLM 调用）。
     */
    private Long agentId;

    /**
     * 上下文聚合策略，对应数据库列 {@code input_strategy}，非空，默认 ALL。
     * CHECK 约束：取值必须为 ALL / LATEST / CUSTOM。
     */
    private String inputStrategy;

    /**
     * CUSTOM 策略时的模板文本，对应数据库列 {@code input_template}，可空。
     * 可用 {@code ${node_key.output}} 引用上游节点的输出。
     */
    private String inputTemplate;

    /**
     * 条件表达式，对应数据库列 {@code condition}，可空。
     * 用于条件分支节点，如 {@code result.contains("yes")}。
     */
    private String condition;

    /**
     * 画布 X 坐标，对应数据库列 {@code position_x}，非空，默认 0。
     * 前端 Vue Flow 可视化用。
     */
    private Integer positionX;

    /**
     * 画布 Y 坐标，对应数据库列 {@code position_y}，非空，默认 0。
     * 前端 Vue Flow 可视化用。
     */
    private Integer positionY;

    /** 创建时间，对应数据库列 {@code created_at}，非空 */
    private OffsetDateTime createdAt;

    /** 更新时间，对应数据库列 {@code updated_at}，非空，由触发器自动维护 */
    private OffsetDateTime updatedAt;
}
