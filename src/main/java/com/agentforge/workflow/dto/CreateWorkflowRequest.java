package com.agentforge.workflow.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.List;

/**
 * 创建工作流请求 DTO。
 *
 * <p>用于 POST /api/v1/workflows 接口。
 * 必须提供 name。nodes 和 edges 为可选，提供时会在创建工作流后保存。
 */
@Data
public class CreateWorkflowRequest {

    /** 工作流名称，必填 */
    @NotBlank(message = "工作流名称不能为空")
    private String name;

    /** 工作流描述，可选 */
    private String description;

    /** 是否公开，可选，默认 false */
    private Boolean isPublic;

    /** 节点列表，可选 */
    private List<WorkflowNodeRequest> nodes;

    /** 边列表，可选 */
    private List<WorkflowEdgeRequest> edges;
}
