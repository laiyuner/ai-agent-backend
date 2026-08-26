package com.agentforge.workflow.dto;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * 工作流节点响应 DTO。
 */
@Data
public class WorkflowNodeResponse {

    /** 主键 ID */
    private Long id;

    /** 节点唯一标识 */
    private String nodeKey;

    /** 节点类型：START / END / AGENT / TOOL / CONDITION */
    private String nodeType;

    /** 节点显示名称（画布标签） */
    private String name;

    /** 关联的 Agent ID */
    private Long agentId;

    /**
     * 节点级 Agent 配置覆盖（JSONB）。
     * 可覆盖键：systemPrompt / llmProvider / llmModel / llmParams / retryCount / timeoutMs / agentType。
     */
    private Map<String, Object> agentOverride;

    /** 上下文聚合策略：ALL / LATEST / CUSTOM */
    private String inputStrategy;

    /** CUSTOM 策略时的模板文本 */
    private String inputTemplate;

    /** 条件表达式 */
    private String condition;

    /** 画布 X 坐标 */
    private Integer positionX;

    /** 画布 Y 坐标 */
    private Integer positionY;

    /** 创建时间 */
    private OffsetDateTime createdAt;

    /** 更新时间 */
    private OffsetDateTime updatedAt;
}
