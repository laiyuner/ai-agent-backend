package com.agentforge.workflow.dto;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 工作流响应 DTO（含节点和边）。
 */
@Data
public class WorkflowResponse {

    /** 主键 ID */
    private Long id;

    /** 工作流名称 */
    private String name;

    /** 工作流描述 */
    private String description;

    /** 状态：DRAFT / PUBLISHED / ARCHIVED */
    private String status;

    /** 版本号 */
    private Integer version;

    /** 所有者用户 ID */
    private Long ownerId;

    /**
     * 创建人显示名称（COALESCE(display_name, username)）。
     *
     * <p>由 Mapper LEFT JOIN user_account 填充，用于前端监控大屏、
     * 工作流列表展示"创建人"，避免前端只能拿到 ownerId 数字。
     */
    private String creatorName;

    /** 是否公开 */
    private Boolean isPublic;

    /** 创建时间 */
    private OffsetDateTime createdAt;

    /** 更新时间 */
    private OffsetDateTime updatedAt;

    /** 节点列表（详情接口填充，列表接口为 null） */
    private List<WorkflowNodeResponse> nodes;

    /** 边列表（详情接口填充，列表接口为 null） */
    private List<WorkflowEdgeResponse> edges;

    /** 节点数量（列表接口填充，避免加载完整节点列表） */
    private Integer nodeCount;

    /** 边数量（列表接口填充，避免加载完整边列表） */
    private Integer edgeCount;
}
