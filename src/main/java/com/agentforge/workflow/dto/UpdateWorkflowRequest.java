package com.agentforge.workflow.dto;

import lombok.Data;

import java.util.List;

/**
 * 更新工作流请求 DTO。
 *
 * <p>用于 PUT /api/v1/workflows/{id} 接口。
 * 所有字段为可选，只有非 null 的字段会被更新（PATCH 语义）。
 *
 * <p>注意：{@code nodes} 和 {@code edges} 字段为 null 时不更新；
 * 非 null 时（包括空列表）全量替换。
 *
 * <p>状态限制：只有 DRAFT 状态的工作流可以更新（PUBLISHED 需先归档）。
 */
@Data
public class UpdateWorkflowRequest {

    /** 工作流名称 */
    private String name;

    /** 工作流描述 */
    private String description;

    /** 是否公开 */
    private Boolean isPublic;

    /** 节点列表，null 不更新，非 null 全量替换 */
    private List<WorkflowNodeRequest> nodes;

    /** 边列表，null 不更新，非 null 全量替换 */
    private List<WorkflowEdgeRequest> edges;
}
