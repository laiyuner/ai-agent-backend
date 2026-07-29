package com.agentforge.run.dto;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * 工作流执行记录响应 DTO。
 *
 * <p>对应 {@link com.agentforge.run.entity.WorkflowRun} 实体，用于 API 响应返回。
 * 包含执行的基本信息和所有节点执行记录。
 */
@Data
public class RunResponse {

    /** 主键 ID */
    private Long id;

    /** 工作流 ID */
    private Long workflowId;

    /**
     * 执行状态：PENDING / RUNNING / SUCCESS / FAILED / TERMINATED。
     */
    private String status;

    /** 工作流输入文本 */
    private String input;

    /** 工作流最终输出文本（终末节点的输出） */
    private String output;

    /** 本次执行累计消耗的 token 总数 */
    private Integer totalTokens;

    /** 执行开始时间 */
    private OffsetDateTime startedAt;

    /** 执行结束时间 */
    private OffsetDateTime finishedAt;

    /**
     * 执行耗时（毫秒），由 startedAt 和 finishedAt 计算。
     * 两者任一为 null 时此字段为 null。
     */
    private Long durationMs;

    /** 失败或终止时的错误信息 */
    private String errorMsg;

    /** 触发执行的用户 ID */
    private Long triggeredBy;

    /** 记录创建时间 */
    private OffsetDateTime createdAt;

    /** 节点执行记录列表，仅在 getRunDetail 时填充 */
    private List<NodeRunResponse> nodeRuns;
}
