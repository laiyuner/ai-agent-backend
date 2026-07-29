package com.agentforge.workflow.entity;

import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 工作流边实体，定义节点之间的有向连接（DAG 边）。
 *
 * <p>对应数据库表 {@code workflow_edge}。
 * 边表示数据流向：source 节点的输出作为 target 节点的输入。
 *
 * <p>约束：
 * <ul>
 *   <li>UNIQUE：(workflow_id, source_node_key, target_node_key)</li>
 *   <li>CHECK：source_node_key <> target_node_key（禁止自环）</li>
 * </ul>
 *
 * <p>DAG 校验（在 Service 层执行）：
 * <ul>
 *   <li>边引用的 source/target 节点必须存在</li>
 *   <li>禁止形成环（通过 Kahn 拓扑排序算法检测）</li>
 * </ul>
 */
@Data
public class WorkflowEdge {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /** 工作流 ID，对应数据库列 {@code workflow_id}，外键引用 workflow.id，删除时级联 */
    private Long workflowId;

    /**
     * 源节点 key，对应数据库列 {@code source_node_key}，非空。
     * 数据流向的起点。
     */
    private String sourceNodeKey;

    /**
     * 目标节点 key，对应数据库列 {@code target_node_key}，非空。
     * 数据流向的终点。
     */
    private String targetNodeKey;

    /** 创建时间，对应数据库列 {@code created_at}，非空 */
    private OffsetDateTime createdAt;
}
