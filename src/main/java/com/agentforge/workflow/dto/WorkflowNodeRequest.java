package com.agentforge.workflow.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

import java.util.Map;

/**
 * 工作流节点请求 DTO（用于 Create/UpdateWorkflowRequest.nodes）。
 */
@Data
public class WorkflowNodeRequest {

    /** 节点唯一标识，必填，在同一工作流内唯一 */
    @NotBlank(message = "节点 key 不能为空")
    private String nodeKey;

    /** 节点类型：START / END / AGENT / TOOL / CONDITION，默认 AGENT */
    private String nodeType;

    /** 节点显示名称（画布标签），可空，空时前端回退使用 nodeKey */
    private String name;

    /** 关联的 Agent ID，可空（条件分支节点无需关联 Agent） */
    private Long agentId;

    /**
     * 节点级 Agent 配置覆盖，可空。
     * 可覆盖键：systemPrompt / llmProvider / llmModel / llmParams / retryCount / timeoutMs / agentType。
     * 执行时按「节点覆写 > Agent 全局配置」合并，为空时使用 Agent 全局配置。
     */
    private Map<String, Object> agentOverride;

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
