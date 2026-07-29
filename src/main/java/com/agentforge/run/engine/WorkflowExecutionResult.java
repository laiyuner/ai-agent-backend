package com.agentforge.run.engine;

import lombok.Builder;
import lombok.Data;

import java.util.Map;

/**
 * 工作流执行结果。
 *
 * <p>由 {@link Scheduler#schedule} 返回，包含整个工作流执行的最终状态、
 * 各节点执行结果、总 token 用量和错误信息。
 *
 * <p>整体状态取值：
 * <ul>
 *   <li>{@code SUCCESS}：所有节点执行成功</li>
 *   <li>{@code FAILED}：某个节点执行失败（不可重试或重试耗尽）</li>
 *   <li>{@code TERMINATED}：用户主动终止执行</li>
 * </ul>
 *
 * <p>提供静态工厂方法 {@link #success}、{@link #failed} 和 {@link #terminated} 简化构建。
 */
@Data
@Builder
public class WorkflowExecutionResult {

    /** 整体状态：{@code SUCCESS} / {@code FAILED} / {@code TERMINATED} */
    private String overallStatus;

    /** 各节点执行结果，key 为节点 nodeKey，value 为 {@link NodeResult} */
    private Map<String, NodeResult> nodeResults;

    /** 工作流执行的总 token 用量（所有成功节点之和） */
    private int totalTokens;

    /** 失败或终止时的错误信息 / 原因 */
    private String errorMsg;

    /**
     * 构建成功结果。
     *
     * @param results 各节点执行结果
     * @param tokens  总 token 用量
     * @return 状态为 SUCCESS 的 {@link WorkflowExecutionResult}
     */
    public static WorkflowExecutionResult success(Map<String, NodeResult> results, int tokens) {
        return WorkflowExecutionResult.builder()
                .overallStatus("SUCCESS")
                .nodeResults(results)
                .totalTokens(tokens)
                .build();
    }

    /**
     * 构建失败结果。
     *
     * @param errorMsg 失败错误信息
     * @param results  已完成的各节点执行结果（含失败节点）
     * @return 状态为 FAILED 的 {@link WorkflowExecutionResult}
     */
    public static WorkflowExecutionResult failed(String errorMsg, Map<String, NodeResult> results) {
        return WorkflowExecutionResult.builder()
                .overallStatus("FAILED")
                .errorMsg(errorMsg)
                .nodeResults(results)
                .build();
    }

    /**
     * 构建终止结果。
     *
     * @param reason  终止原因
     * @param results 已完成的各节点执行结果
     * @return 状态为 TERMINATED 的 {@link WorkflowExecutionResult}
     */
    public static WorkflowExecutionResult terminated(String reason, Map<String, NodeResult> results) {
        return WorkflowExecutionResult.builder()
                .overallStatus("TERMINATED")
                .errorMsg(reason)
                .nodeResults(results)
                .build();
    }
}
