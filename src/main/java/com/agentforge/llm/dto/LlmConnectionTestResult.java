package com.agentforge.llm.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

/**
 * LLM 连接测试结果 DTO。
 *
 * <p>用于 POST /api/v1/llm-providers/{provider}/test 接口响应，
 * 返回连接是否成功、模型响应内容或错误信息。
 */
@Data
@AllArgsConstructor
public class LlmConnectionTestResult {

    /** 连接是否成功 */
    private Boolean success;

    /** 模型返回的消息内容（连接成功时） */
    private String response;

    /** 错误信息（连接失败时） */
    private String error;

    /** 测试耗时（毫秒） */
    private Long elapsedMs;

    /**
     * 构造成功响应。
     *
     * @param response 模型返回内容
     * @param elapsedMs 耗时毫秒
     * @return 成功结果
     */
    public static LlmConnectionTestResult success(String response, Long elapsedMs) {
        return new LlmConnectionTestResult(true, response, null, elapsedMs);
    }

    /**
     * 构造失败响应。
     *
     * @param error 错误信息
     * @param elapsedMs 耗时毫秒
     * @return 失败结果
     */
    public static LlmConnectionTestResult failure(String error, Long elapsedMs) {
        return new LlmConnectionTestResult(false, null, error, elapsedMs);
    }
}
