package com.agentforge.llm.dto;

import lombok.Data;

import java.util.List;

/**
 * 更新 LLM 供应商配置请求 DTO。
 *
 * <p>用于 PUT /api/v1/llm-providers/{provider} 接口（upsert：存在则更新，不存在则新建）。
 * 支持更新 API Key、Base URL、展示元数据和启用状态。
 *
 * <p>字段更新语义：null 表示不更新（保留原值）。新建记录（provider 不存在）时
 * apiKey 必填、baseUrl 必填（V1.8.0 起目录全入库，代码不再提供默认值）。
 */
@Data
public class UpdateLlmProviderRequest {

    /**
     * API Key 明文，将使用 AES-256-GCM 加密后存储。
     * 为 null 或空时不更新（保留原值）；新建记录时必填。
     */
    private String apiKey;

    /**
     * LLM API 基础 URL，为 null 时不更新，传空字符串会清空；
     * 新建记录（自定义供应商）时必填。
     */
    private String baseUrl;

    /** 供应商显示名称（前端展示用），为 null 时不更新 */
    private String displayName;

    /** 默认模型（Agent 抽屉预选用），为 null 时不更新 */
    private String defaultModel;

    /** 可选模型列表（前端模型下拉用），为 null 时不更新 */
    private List<String> supportedModels;

    /**
     * 是否为免密钥供应商（如 Ollama 本地服务），为 null 时不更新。
     * TRUE 时 apiKey 允许为空（执行时由 Java 引擎以占位符下发）。
     */
    private Boolean keyless;

    /** 是否启用，为 null 时不更新 */
    private Boolean enabled;
}
