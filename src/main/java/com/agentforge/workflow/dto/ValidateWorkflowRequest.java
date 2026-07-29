package com.agentforge.workflow.dto;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

import java.util.List;

/**
 * 工作流 DAG 校验请求 DTO。
 *
 * <p>用于 POST /api/v1/workflows/validate 接口。
 * 提供节点和边列表，Service 层执行 DAG 校验：
 * <ul>
 *   <li>节点 nodeKey 唯一性</li>
 *   <li>边引用的 source/target 节点存在</li>
 *   <li>自环检测（source != target）</li>
 *   <li>环检测（Kahn 拓扑排序算法）</li>
 * </ul>
 */
@Data
public class ValidateWorkflowRequest {

    /** 节点列表，必填，至少一个节点 */
    @NotEmpty(message = "节点列表不能为空")
    @Valid
    private List<WorkflowNodeRequest> nodes;

    /** 边列表，可空（单节点工作流无边） */
    @Valid
    private List<WorkflowEdgeRequest> edges;
}
