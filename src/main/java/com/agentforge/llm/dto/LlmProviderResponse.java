package com.agentforge.llm.dto;

import lombok.Data;

import java.util.List;

/**
 * LLM 供应商配置响应 DTO（脱敏视图）。
 *
 * <p>用于 API 响应，不返回原始 API Key，只返回 {@code hasApiKey} 布尔值表示是否已配置。
 * 避免敏感凭证泄露到接口层。
 *
 * <p>列表接口以 {@link com.agentforge.llm.service.LlmProviderCatalog} 内置目录为基底，
 * 即使 llm_provider_config 表中没有记录，也会返回全部内置供应商（目录属性 + keySource=NONE），
 * 保证 LLM 供应商页与 Agent 配置抽屉始终有可选列表。
 */
@Data
public class LlmProviderResponse {

    /** 供应商标识，如 zhipu / deepseek / openai */
    private String provider;

    /** 供应商显示名称（来自内置目录，前端直接展示） */
    private String displayName;

    /** LLM API 基础 URL，为空时使用供应商默认 URL */
    private String baseUrl;

    /** 默认模型（来自内置目录） */
    private String defaultModel;

    /** 可选模型列表（来自内置目录，前端模型下拉用） */
    private List<String> supportedModels;

    /** 是否启用 */
    private Boolean enabled;

    /** 是否已配置 API Key（TRUE=数据库已配置加密存储，FALSE=未配置） */
    private Boolean hasApiKey;

    /**
     * API Key 来源标识：
     * DATABASE=数据库已配置（唯一受支持的来源）；
     * NONE=未配置（执行该供应商的节点会被引擎拒绝，需先在 LLM 供应商页配置）。
     * 注意：生产架构约定 Key 只存数据库，不再有 env 兜底。
     */
    private String keySource;

    /** 创建时间（目录基底且未在数据库配置时为 null） */
    private java.time.OffsetDateTime createdAt;

    /** 更新时间（目录基底且未在数据库配置时为 null） */
    private java.time.OffsetDateTime updatedAt;
}
