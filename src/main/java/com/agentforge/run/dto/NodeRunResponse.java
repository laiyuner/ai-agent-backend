package com.agentforge.run.dto;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.Map;

/**
 * 节点执行记录响应 DTO。
 *
 * <p>对应 {@link com.agentforge.run.entity.NodeRun} 实体，用于 API 响应返回。
 * 包含节点执行的最终状态、输出、token 用量和工具调用记录等信息。
 */
@Data
public class NodeRunResponse {

    /** 主键 ID */
    private Long id;

    /** 节点标识，如 {@code researcher} / {@code analyst} */
    private String nodeKey;

    /** 执行的 Agent ID，可为空（如条件分支节点） */
    private Long agentId;

    /**
     * 执行状态：PENDING / RUNNING / SUCCESS / FAILED / RETRYING / SKIPPED / TERMINATED。
     */
    private String status;

    /** 节点输出文本（Agent 的最终回复或条件分支的判断结果） */
    private String output;

    /**
     * 节点输入上下文，含上游节点输出聚合 / 模板渲染结果。
     * 对应 NodeRun.inputContext（JSONB），通过 JsonObjectMapTypeHandler 映射为 Map。
     */
    private Map<String, Object> inputContext;

    /**
     * token 用量明细，如 {@code {"prompt_tokens":100,"completion_tokens":200,"total_tokens":300}}。
     */
    private Map<String, Object> tokensUsed;

    /** 工具调用记录 */
    private Map<String, Object> toolCalls;

    /** 已重试次数，从 0 开始 */
    private Integer retryCount;

    /** 节点执行开始时间 */
    private OffsetDateTime startedAt;

    /** 节点执行结束时间 */
    private OffsetDateTime finishedAt;

    /** 失败或终止时的错误信息 */
    private String errorMsg;
}
