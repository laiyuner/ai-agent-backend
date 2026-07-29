package com.agentforge.llm.entity;

import lombok.Data;

import java.time.OffsetDateTime;

/**
 * LLM 供应商配置实体。
 *
 * <p>对应数据库表 {@code llm_provider_config}，存储加密后的 API Key 和连接参数。
 * 每个供应商（如 zhipu、deepseek、openai）对应一行记录，{@code provider} 字段全局唯一。
 *
 * <p>安全设计：
 * <ul>
 *   <li>{@code apiKeyEncrypted} 使用 AES-256-GCM 加密后存储（BYTEA），解密需通过
 *       {@link com.agentforge.common.CryptoUtil#decrypt(byte[])} 完成</li>
 *   <li>接口层返回时不应直接暴露 {@code apiKeyEncrypted}，应转换为 {@code hasApiKey} 布尔值</li>
 * </ul>
 */
@Data
public class LlmProviderConfig {

    /** 主键 ID，对应数据库列 {@code id}，非空，自增 */
    private Long id;

    /**
     * 供应商标识，对应数据库列 {@code provider}，非空，全局唯一。
     * 取值如 {@code zhipu}（智谱）、{@code deepseek}（深度求索）、{@code openai}（OpenAI）。
     */
    private String provider;

    /**
     * 加密后的 API Key，对应数据库列 {@code api_key_encrypted}，非空。
     * <p>加密格式：AES-256-GCM，密文结构为 [12 字节 IV][密文 + 16 字节 auth tag]。
     * 解密时使用 {@link com.agentforge.common.CryptoUtil#decrypt(byte[])}。
     */
    private byte[] apiKeyEncrypted;

    /**
     * LLM API 基础 URL，对应数据库列 {@code base_url}，可空。
     * 为空时使用供应商默认 URL（如智谱默认 {@code https://open.bigmodel.cn/api/paas/v4}）。
     */
    private String baseUrl;

    /** 是否启用，对应数据库列 {@code enabled}，非空，默认 TRUE */
    private Boolean enabled;

    /** 创建时间，对应数据库列 {@code created_at}，非空，由数据库默认值填充 */
    private OffsetDateTime createdAt;

    /** 更新时间，对应数据库列 {@code updated_at}，非空，每次更新自动刷新 */
    private OffsetDateTime updatedAt;
}
