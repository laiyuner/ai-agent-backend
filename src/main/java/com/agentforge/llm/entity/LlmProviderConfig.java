package com.agentforge.llm.entity;

import lombok.Data;

import java.time.OffsetDateTime;
import java.util.List;

/**
 * LLM 供应商配置实体。
 *
 * <p>对应数据库表 {@code llm_provider_config}，存储加密后的 API Key、连接参数
 * 和展示元数据（V1.8.0 起供应商目录整体入库，代码内置目录已移除）。
 * 每个供应商（如 zhipu、deepseek、openai、自定义 qwen 等）对应一行记录，
 * {@code provider} 字段全局唯一。增删供应商 = 增删数据库行。
 *
 * <p>安全设计：
 * <ul>
 *   <li>{@code apiKeyEncrypted} 使用 AES-256-GCM 加密后存储（BYTEA），解密需通过
 *       {@link com.agentforge.common.CryptoUtil#decrypt(byte[])} 完成</li>
 *   <li>{@code apiKeyEncrypted} 可为 null（V1.8.0 起密钥非空约束放开）：
 *       种子行未配置密钥时为 null，接口层转换为 {@code hasApiKey=false}</li>
 *   <li>接口层返回时不应直接暴露 {@code apiKeyEncrypted}，应转换为 {@code hasApiKey} 布尔值</li>
 * </ul>
 */
@Data
public class LlmProviderConfig {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /**
     * 供应商标识，对应数据库列 {@code provider}，非空，全局唯一。
     * 取值如 {@code zhipu}（智谱）、{@code deepseek}（深度求索）、{@code openai}（OpenAI），
     * 以及用户自定义供应商（如 {@code qwen}、{@code my-gateway}，限小写字母/数字/连字符）。
     */
    private String provider;

    /**
     * 加密后的 API Key，对应数据库列 {@code api_key_encrypted}，可为 null（未配置）。
     * <p>加密格式：AES-256-GCM，密文结构为 [12 字节 IV][密文 + 16 字节 auth tag]。
     * 解密时使用 {@link com.agentforge.common.CryptoUtil#decrypt(byte[])}。
     */
    private byte[] apiKeyEncrypted;

    /**
     * LLM API 基础 URL，对应数据库列 {@code base_url}，可空。
     * <p>注意：执行引擎（路线 B）不做默认值解析，该列由页面保存时写入
     * （种子行已带默认 URL，自定义供应商新增时必填）。
     */
    private String baseUrl;

    /**
     * 供应商显示名称，对应数据库列 {@code display_name}，可空。
     * 前端 LLM 供应商页与 Agent 抽屉展示用（如「智谱开放平台 (BigModel)」）。
     */
    private String displayName;

    /**
     * 默认模型，对应数据库列 {@code default_model}，可空。
     * Agent 抽屉选中该供应商时预选的模型（建 Agent 时仍需显式选择，最终值以 Agent 配置为准）。
     */
    private String defaultModel;

    /**
     * 可选模型列表，对应数据库列 {@code supported_models}（JSONB 字符串数组），非空，默认 []。
     * 前端模型下拉用；通过 {@link com.agentforge.common.JsonStringListTypeHandler} 映射。
     */
    private List<String> supportedModels;

    /**
     * 是否为免密钥供应商，对应数据库列 {@code keyless}，非空，默认 FALSE。
     * TRUE 时（如 Ollama 本地服务）允许 {@code apiKeyEncrypted} 为空——
     * 执行引擎以占位符（"keyless"）下发 gRPC，Python 端无感知。
     */
    private Boolean keyless;

    /** 是否启用，对应数据库列 {@code enabled}，非空，默认 TRUE */
    private Boolean enabled;

    /** 创建时间，对应数据库列 {@code created_at}，非空，由数据库默认值填充 */
    private OffsetDateTime createdAt;

    /** 更新时间，对应数据库列 {@code updated_at}，非空，每次更新自动刷新 */
    private OffsetDateTime updatedAt;
}
