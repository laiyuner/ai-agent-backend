package com.agentforge.workflow.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 工作流节点请求 DTO（用于 Create/UpdateWorkflowRequest.nodes）。
 */
@Data
public class WorkflowNodeRequest {

    /** 节点唯一标识，必填，在同一工作流内唯一 */
    @NotBlank(message = "节点 key 不能为空")
    private String nodeKey;

    /** 关联的 Agent ID，可空（条件分支节点无需关联 Agent） */
    private Long agentId;

    /** 上下文聚合策略：ALL / LATEST / CUSTOM，默认 ALL */
    private String inputStrategy;

    /** CUSTOM 策略时的模板文本，可空 */
    private String inputTemplate;

    /** 条件表达式，可空，用于条件分支节点 */
    private String condition;

    /** 画布 X 坐标，默认 0 */
    private Integer positionX;

    /** 画布 Y 坐标，默认 0 */
    private Integer positionY;
}
