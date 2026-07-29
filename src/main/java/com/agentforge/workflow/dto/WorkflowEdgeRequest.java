package com.agentforge.workflow.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 工作流边请求 DTO（用于 Create/UpdateWorkflowRequest.edges）。
 */
@Data
public class WorkflowEdgeRequest {

    /** 源节点 key，必填 */
    @NotBlank(message = "源节点 key 不能为空")
    private String sourceNodeKey;

    /** 目标节点 key，必填 */
    @NotBlank(message = "目标节点 key 不能为空")
    private String targetNodeKey;
}
