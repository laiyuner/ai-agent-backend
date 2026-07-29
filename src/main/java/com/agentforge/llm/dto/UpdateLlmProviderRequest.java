package com.agentforge.llm.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 更新 LLM 供应商配置请求 DTO。
 *
 * <p>用于 PUT /api/v1/llm-providers/{provider} 接口。
 * 支持更新 API Key、Base URL 和启用状态。
 *
 * <p>当 {@code apiKey} 为 null 或空字符串时，不更新 API Key（保留原值）。
 * 当 {@code baseUrl} 为 null 时不更新，传空字符串会清空 baseUrl。
 */
@Data
public class UpdateLlmProviderRequest {

    /**
     * API Key 明文，将使用 AES-256-GCM 加密后存储。
     * 为 null 或空时不更新（保留原值）。
     */
    private String apiKey;

    /** LLM API 基础 URL，为 null 时不更新，传空字符串会清空 */
    private String baseUrl;

    /** 是否启用，为 null 时不更新 */
    private Boolean enabled;
}
