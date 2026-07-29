package com.agentforge.llm.dto;

import lombok.Data;

/**
 * LLM 供应商配置响应 DTO（脱敏视图）。
 *
 * <p>用于 API 响应，不返回原始 API Key，只返回 {@code hasApiKey} 布尔值表示是否已配置。
 * 避免敏感凭证泄露到接口层。
 */
@Data
public class LlmProviderResponse {

    /** 供应商标识，如 zhipu / deepseek / openai */
    private String provider;

    /** LLM API 基础 URL，为空时使用供应商默认 URL */
    private String baseUrl;

    /** 是否启用 */
    private Boolean enabled;

    /** 是否已配置 API Key（TRUE=已配置加密存储，FALSE=未配置） */
    private Boolean hasApiKey;

    /** 创建时间 */
    private java.time.OffsetDateTime createdAt;

    /** 更新时间 */
    private java.time.OffsetDateTime updatedAt;
}
