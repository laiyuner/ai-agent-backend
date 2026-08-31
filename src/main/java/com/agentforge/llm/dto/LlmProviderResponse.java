package com.agentforge.llm.dto;

import lombok.Data;

import java.util.List;

/**
 * LLM 供应商配置响应 DTO（脱敏视图）。
 *
 * <p>用于 API 响应，不返回原始 API Key，只返回 {@code hasApiKey} 布尔值表示是否已配置。
 * 避免敏感凭证泄露到接口层。
 *
 * <p>V1.8.0 起供应商目录整体入库（代码内置目录已移除），全部字段直接来自
 * {@code llm_provider_config} 表行；内置三家为迁移种子行（密钥待用户配置），
 * 自定义供应商经 PUT upsert 创建，与内置行结构完全一致。
 */
@Data
public class LlmProviderResponse {

    /** 供应商标识，如 zhipu / deepseek / openai / 自定义 qwen */
    private String provider;

    /** 供应商显示名称（数据库 display_name 列，前端直接展示） */
    private String displayName;

    /** LLM API 基础 URL（数据库 base_url 列） */
    private String baseUrl;

    /** 默认模型（数据库 default_model 列，Agent 抽屉预选用） */
    private String defaultModel;

    /** 可选模型列表（数据库 supported_models 列，前端模型下拉用） */
    private List<String> supportedModels;

    /** 是否启用 */
    private Boolean enabled;

    /** 是否已配置 API Key（TRUE=数据库已配置加密存储，FALSE=未配置） */
    private Boolean hasApiKey;

    /**
     * API Key 来源标识：
     * DATABASE=数据库已配置（唯一受支持的来源）；
     * NONE=未配置（keyless=TRUE 的本地服务除外，其余执行会被引擎拒绝，需先在 LLM 供应商页配置）。
     * 注意：生产架构约定 Key 只存数据库，不再有 env 兜底。
     */
    private String keySource;

    /**
     * 是否为免密钥供应商（如 Ollama 本地服务）。
     * TRUE 时 hasApiKey=false 不代表不可用——执行无需密钥（Java 引擎占位符下发）。
     */
    private Boolean keyless;

    /** 创建时间（数据库行创建时间；种子行为迁移执行时间） */
    private java.time.OffsetDateTime createdAt;

    /** 更新时间（数据库行最后更新时间） */
    private java.time.OffsetDateTime updatedAt;
}
