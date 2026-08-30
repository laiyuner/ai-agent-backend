package com.agentforge.workflow.entity;

import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 工作流配置实体。
 *
 * <p>对应数据库表 {@code workflow}，定义 DAG 工作流的元信息。
 * 一个工作流包含多个节点（{@link WorkflowNode}）和边（{@link WorkflowEdge}），
 * 节点通过边连接形成有向无环图（DAG）。
 *
 * <p>状态机：
 * <ul>
 *   <li>{@code DRAFT}：草稿状态，可编辑节点和边</li>
 *   <li>{@code PUBLISHED}：已发布，可执行，不可编辑（需先归档再编辑）</li>
 *   <li>{@code ARCHIVED}：已归档，不可执行，可重新发布</li>
 * </ul>
 *
 * <p>权限模型：
 * <ul>
 *   <li>owner_id 标识资源所有者</li>
 *   <li>is_public=TRUE 时对所有用户可见可用</li>
 * </ul>
 */
@Data
public class Workflow {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /** 工作流名称，对应数据库列 {@code name}，非空 */
    private String name;

    /** 工作流描述，对应数据库列 {@code description}，可空 */
    private String description;

    /**
     * 状态，对应数据库列 {@code status}，非空，默认 DRAFT。
     * CHECK 约束：取值必须为 DRAFT / PUBLISHED / ARCHIVED。
     */
    private String status;

    /**
     * 版本号，对应数据库列 {@code version}，非空，默认 1。
     * 每次发布（status → PUBLISHED）时递增。
     */
    private Integer version;

    /** 所有者用户 ID，对应数据库列 {@code owner_id}，外键引用 user_account.id */
    private Long ownerId;

    /**
     * 所有者显示名称（非持久化字段）。
     *
     * <p>仅由 Mapper 查询 LEFT JOIN user_account 时填充
     * （COALESCE(display_name, username)），用于列表页/监控大屏展示"创建人"；
     * 未 JOIN 的查询场景为 null。
     */
    private String ownerName;

    /**
     * 是否公开，对应数据库列 {@code is_public}，非空，默认 FALSE。
     * TRUE 时对所有用户可见可用。
     */
    private Boolean isPublic;

    /** 创建时间，对应数据库列 {@code created_at}，非空 */
    private OffsetDateTime createdAt;

    /** 更新时间，对应数据库列 {@code updated_at}，非空，由触发器自动维护 */
    private OffsetDateTime updatedAt;

    /** 节点数量（非数据库列，列表查询时通过子查询填充） */
    private Integer nodeCount;

    /** 边数量（非数据库列，列表查询时通过子查询填充） */
    private Integer edgeCount;
}
