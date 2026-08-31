package com.agentforge.llm.service;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * LLM 供应商目录（内置静态注册表）。
 *
 * <p>设计定位：LLM 供应商页与 Agent 配置抽屉的"可选供应商列表"的唯一事实来源。
 * 此前该目录（供应商显示名、默认模型、模型列表）硬编码在前端 {@code mapLlmDtoToLlm} 中，
 * 前后端各自维护容易漂移，现收归后端统一下发。
 *
 * <p>目录与 Python Runtime 的 {@code LLMProviderFactory.PROVIDER_DEFAULTS} 严格对齐，
 * 仅收录执行链路真正支持的供应商（zhipu / deepseek / openai），
 * 避免"前端能选、执行必挂"的目录虚胖问题。
 *
 * <p>密钥来源说明：生产环境 Java 与 Python 部署在不同目录，无法读取彼此的 .env，
 * 因此架构上约定 <b>API Key 只存数据库</b>（llm_provider_config 表，AES-256-GCM 加密），
 * 由 Java 执行引擎解密后随 gRPC 请求下发给 Python Runtime，Python 端不做任何本地兜底。
 */
public final class LlmProviderCatalog {

    /** 单个供应商的目录条目 */
    public record CatalogEntry(
            /** 供应商标识（与 llm_provider_config.provider、Python PROVIDER_DEFAULTS 的 key 一致） */
            String provider,
            /** 显示名称（前端展示用） */
            String displayName,
            /** 默认 Base URL（与 Python 侧默认值保持一致，页面未配置时展示） */
            String baseUrl,
            /** 默认模型 */
            String defaultModel,
            /** 可选模型列表（前端下拉用） */
            List<String> supportedModels) {
    }

    /** 内置目录（不可变）。顺序即前端展示顺序 */
    private static final List<CatalogEntry> ENTRIES = List.of(
            new CatalogEntry(
                    "zhipu",
                    "智谱开放平台 (BigModel)",
                    "https://open.bigmodel.cn/api/paas/v4",
                    "glm-4-flash",
                    List.of("glm-4-flash", "glm-4-plus", "glm-4-air")),
            new CatalogEntry(
                    "deepseek",
                    "DeepSeek API 网关",
                    "https://api.deepseek.com/v1",
                    "deepseek-chat",
                    List.of("deepseek-chat", "deepseek-reasoner", "deepseek-coder")),
            new CatalogEntry(
                    "openai",
                    "OpenAI 官方 API",
                    "https://api.openai.com/v1",
                    "gpt-4o-mini",
                    List.of("gpt-4o", "gpt-4o-mini", "o1-preview")));

    /** provider -> 条目 的快速索引 */
    private static final Map<String, CatalogEntry> INDEX =
            ENTRIES.stream().collect(java.util.stream.Collectors.toMap(CatalogEntry::provider, e -> e));

    private LlmProviderCatalog() {
        // 静态注册表，禁止实例化
    }

    /**
     * 获取全部目录条目。
     *
     * @return 不可变条目列表，顺序即前端展示顺序
     */
    public static List<CatalogEntry> all() {
        return ENTRIES;
    }

    /**
     * 按供应商标识查找目录条目。
     *
     * @param provider 供应商标识（大小写不敏感）
     * @return 目录条目；不在目录内（含 Python Runtime 不支持的供应商）返回 empty
     */
    public static Optional<CatalogEntry> find(String provider) {
        if (provider == null || provider.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(INDEX.get(provider.trim().toLowerCase()));
    }
}
