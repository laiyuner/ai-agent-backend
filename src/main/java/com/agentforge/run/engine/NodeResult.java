package com.agentforge.run.engine;

import lombok.Builder;
import lombok.Data;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 节点执行结果。
 *
 * <p>由 {@link NodeRunner#execute} 返回，包含节点执行的输出文本、token 用量、
 * 工具调用记录、执行时长和执行状态。
 *
 * <p>状态取值：
 * <ul>
 *   <li>{@code SUCCESS}：执行成功，{@code output} 包含 LLM 回复</li>
 *   <li>{@code FAILED}：执行失败，{@code errorMsg} 包含错误信息</li>
 * </ul>
 *
 * <p>提供静态工厂方法 {@link #success} 和 {@link #failed} 简化构建。
 */
@Data
@Builder
public class NodeResult {

    /** 节点输出文本（LLM 回复内容） */
    private String output;

    /** 提示词 token 数 */
    private int promptTokens;

    /** 补全 token 数 */
    private int completionTokens;

    /** 总 token 数（prompt + completion） */
    private int totalTokens;

    /** 工具调用记录列表，每次调用含工具名、入参、出参等字段 */
    private List<Map<String, Object>> toolCalls;

    /** 执行耗时（毫秒） */
    private long durationMs;

    /** 执行状态：{@code SUCCESS} 或 {@code FAILED} */
    private String status;

    /** 失败时的错误信息 */
    private String errorMsg;

    /** 节点输入上下文（上游节点输出聚合 / 工作流初始输入） */
    private String inputContext;

    /**
     * 构建成功结果。
     *
     * @param output           节点输出文本
     * @param promptTokens     提示词 token 数
     * @param completionTokens 补全 token 数
     * @param totalTokens      总 token 数
     * @param durationMs       执行耗时（毫秒）
     * @return 状态为 SUCCESS 的 {@link NodeResult}
     */
    public static NodeResult success(String output, int promptTokens, int completionTokens,
                                     int totalTokens, long durationMs) {
        return NodeResult.builder()
                .output(output)
                .promptTokens(promptTokens)
                .completionTokens(completionTokens)
                .totalTokens(totalTokens)
                .durationMs(durationMs)
                .status("SUCCESS")
                .toolCalls(new ArrayList<>())
                .build();
    }

    /**
     * 构建失败结果。
     *
     * @param errorMsg   错误信息
     * @param durationMs 执行耗时（毫秒）
     * @return 状态为 FAILED 的 {@link NodeResult}
     */
    public static NodeResult failed(String errorMsg, long durationMs) {
        return NodeResult.builder()
                .errorMsg(errorMsg)
                .durationMs(durationMs)
                .status("FAILED")
                .build();
    }
}
