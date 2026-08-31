package com.agentforge.llm.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.CryptoUtil;
import com.agentforge.common.ErrorCode;
import com.agentforge.llm.dto.LlmConnectionTestResult;
import com.agentforge.llm.dto.LlmProviderResponse;
import com.agentforge.llm.dto.UpdateLlmProviderRequest;
import com.agentforge.llm.entity.LlmProviderConfig;
import com.agentforge.llm.mapper.LlmProviderConfigMapper;
import com.agentforge.agent.mapper.AgentMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.stream.Collectors;

/**
 * LLM 供应商配置服务，提供配置查询、更新、删除、连接测试和密钥解密能力。
 *
 * <p>核心职责：
 * <ul>
 *   <li>{@link #list()}：返回所有供应商配置（脱敏，不暴露原始 API Key）。
 *       V1.8.0 起供应商目录整体入库（代码内置目录已移除），纯查库</li>
 *   <li>{@link #update(String, UpdateLlmProviderRequest)}：更新或创建供应商配置（upsert），
 *       API Key 通过 {@link CryptoUtil} 加密后存储，支持更新展示元数据</li>
 *   <li>{@link #delete(String)}：删除供应商配置行（含 Agent 引用检查）</li>
 *   <li>{@link #testConnection(String)}：用 Java HttpClient 调用 LLM API 验证连接和凭证有效性</li>
 *   <li>{@link #getDecryptedApiKey(String)}：解密返回明文 API Key，供执行引擎下发给 Python Runtime</li>
 * </ul>
 *
 * <p>安全说明：
 * <ul>
 *   <li>API Key 加密存储在 {@code llm_provider_config.api_key_encrypted}（BYTEA，
 *       未配置时为 null——种子行初始状态）</li>
 *   <li>接口返回时只暴露 {@code hasApiKey} 布尔值，绝不返回明文或密文</li>
 *   <li>连接测试时在内存中临时解密，不持久化明文</li>
 * </ul>
 */
@Slf4j
@Service
public class LlmProviderService {

    /** 连接测试超时时间（秒） */
    private static final int CONNECTION_TEST_TIMEOUT_SECONDS = 15;

    private final LlmProviderConfigMapper llmProviderConfigMapper;
    private final AgentMapper agentMapper;
    private final CryptoUtil cryptoUtil;

    public LlmProviderService(LlmProviderConfigMapper llmProviderConfigMapper,
                              AgentMapper agentMapper,
                              CryptoUtil cryptoUtil) {
        this.llmProviderConfigMapper = llmProviderConfigMapper;
        this.agentMapper = agentMapper;
        this.cryptoUtil = cryptoUtil;
    }

    /**
     * 查询全部供应商配置列表，返回脱敏视图。
     *
     * <p>V1.8.0 起供应商目录整体入库（代码内置目录已移除），本方法纯查库：
     * 每个供应商（内置种子行 + 自定义行）就是 {@code llm_provider_config} 的一行，
     * 按 id 升序返回（种子三家居前，自定义供应商在后）。
     *
     * <p>响应语义：
     * <ul>
     *   <li>{@code hasApiKey=true / keySource=DATABASE}：已配置密钥（加密存储），可执行</li>
     *   <li>{@code hasApiKey=false / keySource=NONE}：未配置密钥（种子行初始状态），
     *       引用该供应商的节点执行时会被引擎 fail-fast</li>
     * </ul>
     *
     * @return 供应商配置响应列表（不含原始 API Key）
     */
    public List<LlmProviderResponse> list() {
        return llmProviderConfigMapper.findAll().stream()
                .map(this::toResponse)
                .collect(Collectors.toList());
    }

    /**
     * 更新或创建供应商配置（upsert 语义）。
     *
     * <p>逻辑：
     * <ol>
     *   <li>判断 {@code provider} 是否已存在</li>
     *   <li>存在则 UPDATE：仅更新请求中非 null 的字段（apiKey/baseUrl/enabled）</li>
     *   <li>不存在则 INSERT：必须提供 apiKey（加密后存储），否则抛 PARAM_MISSING</li>
     * </ol>
     *
     * @param provider 供应商标识（如 zhipu、deepseek、openai）
     * @param request 更新请求，apiKey 为 null 时不更新原值
     * @return 更新后的配置响应（脱敏）
     * @throws BusinessException 当供应商不存在且请求未提供 apiKey 时抛出 {@link ErrorCode#PARAM_MISSING}
     */
    @Transactional
    public LlmProviderResponse update(String provider, UpdateLlmProviderRequest request) {
        // 防御性 trim：避免路径参数或前端输入带入首尾空格导致后续查询失效
        String normalizedProvider = provider == null ? "" : provider.trim();
        if (normalizedProvider.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_MISSING, "provider 不能为空");
        }
        // provider 会进入 URL 路径和 agent.llm_provider 外键式引用，限定安全字符集
        // （小写字母/数字/连字符，如 qwen / hunyuan / my-gateway），防注入与路由歧义
        if (!normalizedProvider.matches("[a-z0-9-]+")) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "provider 标识只能包含小写字母、数字和连字符：" + normalizedProvider);
        }

        boolean exists = llmProviderConfigMapper.existsByProvider(normalizedProvider);

        if (exists) {
            LlmProviderConfig updateConfig = new LlmProviderConfig();
            updateConfig.setProvider(normalizedProvider);

            // apiKey 非空时加密后更新
            if (request.getApiKey() != null && !request.getApiKey().isBlank()) {
                updateConfig.setApiKeyEncrypted(cryptoUtil.encrypt(request.getApiKey()));
            }

            // baseUrl 非空时更新（空字符串会清空）
            if (request.getBaseUrl() != null) {
                updateConfig.setBaseUrl(request.getBaseUrl());
            }

            // 展示元数据（V1.8.0 目录入库）：非 null 时更新
            if (request.getDisplayName() != null) {
                updateConfig.setDisplayName(request.getDisplayName());
            }
            if (request.getDefaultModel() != null) {
                updateConfig.setDefaultModel(request.getDefaultModel());
            }
            if (request.getSupportedModels() != null) {
                updateConfig.setSupportedModels(request.getSupportedModels());
            }

            // enabled 非空时更新
            if (request.getEnabled() != null) {
                updateConfig.setEnabled(request.getEnabled());
            }

            // 免密钥标志（V1.9.0）：非空时更新（如把 ollama 切回需要密钥的网关）
            if (request.getKeyless() != null) {
                updateConfig.setKeyless(request.getKeyless());
            }

            llmProviderConfigMapper.update(updateConfig);
            log.info("更新 LLM 供应商配置：provider={}, updateApiKey={}, updateBaseUrl={}, updateMeta={}, updateKeyless={}, updateEnabled={}",
                    normalizedProvider, request.getApiKey() != null, request.getBaseUrl() != null,
                    request.getDisplayName() != null || request.getSupportedModels() != null,
                    request.getKeyless(), request.getEnabled());
        } else {
            // 新建配置（自定义供应商）：baseUrl 必填；apiKey 必填除非 keyless（V1.9.0）
            //（V1.8.0 目录全入库，代码不再提供任何默认值；执行引擎只读库）
            boolean keyless = Boolean.TRUE.equals(request.getKeyless());
            if (!keyless && (request.getApiKey() == null || request.getApiKey().isBlank())) {
                throw new BusinessException(ErrorCode.PARAM_MISSING,
                        "新建供应商配置 " + normalizedProvider + " 必须提供 apiKey"
                                + "（本地免密钥服务可设置 keyless=true 豁免）");
            }
            if (request.getBaseUrl() == null || request.getBaseUrl().isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_MISSING,
                        "新建供应商配置 " + normalizedProvider + " 必须提供 baseUrl"
                                + "（目录已全入库，无代码默认值可回退）");
            }

            LlmProviderConfig newConfig = new LlmProviderConfig();
            newConfig.setProvider(normalizedProvider);
            // keyless 供应商（如 Ollama）允许不配密钥
            if (request.getApiKey() != null && !request.getApiKey().isBlank()) {
                newConfig.setApiKeyEncrypted(cryptoUtil.encrypt(request.getApiKey()));
            }
            newConfig.setBaseUrl(request.getBaseUrl());
            newConfig.setDisplayName(request.getDisplayName());
            newConfig.setDefaultModel(request.getDefaultModel());
            newConfig.setSupportedModels(request.getSupportedModels() != null ? request.getSupportedModels() : List.of());
            newConfig.setKeyless(keyless);
            newConfig.setEnabled(request.getEnabled() != null ? request.getEnabled() : true);

            llmProviderConfigMapper.insert(newConfig);
            log.info("新建 LLM 供应商配置：provider={}", normalizedProvider);
        }

        // 返回更新后的配置
        LlmProviderConfig updated = llmProviderConfigMapper.findByProvider(normalizedProvider);
        return toResponse(updated);
    }

    /**
     * 删除供应商配置记录。
     *
     * <p>V1.8.0 起目录全入库，删除语义统一：删除该供应商的数据库行，
     * 内置种子行与自定义行同等对待——删除后从列表消失（需重新配置/添加才能恢复）。
     *
     * <p>安全约束：若有 Agent 的 {@code llm_provider} 引用该供应商，则拒绝删除
     * （引用它的 Agent 执行时会因 Key 缺失 fail-fast），提示先改绑这些 Agent。
     *
     * @param provider 供应商标识
     * @throws BusinessException 当配置不存在，或仍有 Agent 引用该供应商时抛出
     */
    @Transactional
    public void delete(String provider) {
        String normalizedProvider = provider == null ? "" : provider.trim();
        if (normalizedProvider.isEmpty()) {
            throw new BusinessException(ErrorCode.PARAM_MISSING, "provider 不能为空");
        }

        if (!llmProviderConfigMapper.existsByProvider(normalizedProvider)) {
            throw new BusinessException(ErrorCode.LLM_PROVIDER_NOT_FOUND,
                    "供应商配置不存在：" + normalizedProvider);
        }

        // 引用检查：防止删除后引用它的 Agent 执行链断裂
        int agentCount = agentMapper.countByLlmProvider(normalizedProvider);
        if (agentCount > 0) {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    String.format("仍有 %d 个 Agent 在使用供应商「%s」，请先在 Agent 管理中修改这些 Agent 的供应商后再删除",
                            agentCount, normalizedProvider));
        }

        llmProviderConfigMapper.deleteByProvider(normalizedProvider);
        log.info("删除 LLM 供应商配置：provider={}", normalizedProvider);
    }

    /**
     * 测试 LLM 连接，验证 API Key 和 Base URL 是否可用。
     *
     * <p>当前仅支持智谱（zhipu）供应商的连接测试。其他供应商返回未支持提示。
     *
     * @param provider 供应商标识
     * @return 连接测试结果（成功返回模型响应，失败返回错误信息）
     * @throws BusinessException 当供应商配置不存在时抛出 {@link ErrorCode#LLM_PROVIDER_NOT_FOUND}
     */
    public LlmConnectionTestResult testConnection(String provider) {
        LlmProviderConfig config = llmProviderConfigMapper.findByProvider(provider);
        if (config == null) {
            throw new BusinessException(ErrorCode.LLM_PROVIDER_NOT_FOUND);
        }

        if (!Boolean.TRUE.equals(config.getEnabled())) {
            return LlmConnectionTestResult.failure("供应商 " + provider + " 当前已禁用", 0L);
        }

        // V1.9.0：测试协议通用化——全部供应商按 OpenAI 兼容接口探测
        //（智谱/DeepSeek/千问/混元/Ollama 均提供 OpenAI 兼容端点，无需按 provider 特判）
        boolean keyless = Boolean.TRUE.equals(config.getKeyless());

        // 解密 API Key（未配置且非 keyless 时直接返回失败）
        String apiKey = null;
        if (config.getApiKeyEncrypted() != null && config.getApiKeyEncrypted().length > 0) {
            try {
                apiKey = cryptoUtil.decrypt(config.getApiKeyEncrypted());
            } catch (BusinessException e) {
                return LlmConnectionTestResult.failure("API Key 解密失败：" + e.getMessage(), 0L);
            }
        } else if (!keyless) {
            return LlmConnectionTestResult.failure(
                    "供应商 " + provider + " 尚未配置 API Key，请先在页面保存密钥后再测试", 0L);
        }

        if (config.getBaseUrl() == null || config.getBaseUrl().isBlank()) {
            return LlmConnectionTestResult.failure(
                    "供应商 " + provider + " 未配置 Base URL，无法发起测试", 0L);
        }

        if (config.getDefaultModel() == null || config.getDefaultModel().isBlank()) {
            return LlmConnectionTestResult.failure(
                    "供应商 " + provider + " 未配置默认模型，无法构造测试请求（请编辑供应商补齐）", 0L);
        }

        long startTime = System.currentTimeMillis();
        try {
            String response = doTestConnection(config, apiKey);
            long elapsed = System.currentTimeMillis() - startTime;
            return LlmConnectionTestResult.success(response, elapsed);
        } catch (Exception e) {
            long elapsed = System.currentTimeMillis() - startTime;
            log.warn("LLM 连接测试失败：provider={}, error={}", provider, e.getMessage());
            return LlmConnectionTestResult.failure(e.getMessage(), elapsed);
        }
    }

    /**
     * 获取供应商的解密后 API Key，供 Phase 3/4 的 Python Runtime 使用。
     *
     * <p>此方法不应暴露到接口层，仅限内部调用。
     *
     * @param provider 供应商标识
     * @return 解密后的明文 API Key
     * @throws BusinessException 当供应商配置不存在时抛出 {@link ErrorCode#LLM_PROVIDER_NOT_FOUND}
     */
    public String getDecryptedApiKey(String provider) {
        LlmProviderConfig config = llmProviderConfigMapper.findByProvider(provider);
        if (config == null) {
            throw new BusinessException(ErrorCode.LLM_PROVIDER_NOT_FOUND);
        }
        return cryptoUtil.decrypt(config.getApiKeyEncrypted());
    }

    // ============ 私有方法 ============

    /**
     * 执行实际的 LLM API 调用（V1.9.0 通用化）。
     *
     * <p>全部供应商按标准 OpenAI 兼容协议探测：POST {baseUrl}/chat/completions，
     * 使用该供应商数据库配置的默认模型构造最小请求，验证 URL 可达、凭证有效
     * （keyless 供应商跳过凭证校验）和模型可用性。
     *
     * @param config 供应商配置（baseUrl / defaultModel 来自数据库，测试前已校验非空）
     * @param apiKey 解密后的明文 Key；keyless 供应商未配置密钥时为 null（不发 Authorization 头）
     */
    private String doTestConnection(LlmProviderConfig config, String apiKey) throws Exception {
        String url = config.getBaseUrl().replaceAll("/$", "") + "/chat/completions";

        // 最小请求体：发送 "hi"，max_tokens=1，只验证连接和凭证
        String requestBody = String.format(
                "{\"model\":\"%s\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"max_tokens\":1}",
                config.getDefaultModel());

        HttpRequest.Builder requestBuilder = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .timeout(Duration.ofSeconds(CONNECTION_TEST_TIMEOUT_SECONDS));

        // 免密钥供应商（如 Ollama）未配置 Key 时不携带 Authorization 头
        if (apiKey != null && !apiKey.isBlank()) {
            requestBuilder.header("Authorization", "Bearer " + apiKey);
        }

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(CONNECTION_TEST_TIMEOUT_SECONDS))
                .build();

        HttpResponse<String> response = httpClient.send(requestBuilder.build(),
                HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return extractContentFromResponse(response.body());
        } else {
            throw new BusinessException(ErrorCode.LLM_CONNECTION_ERROR,
                    "供应商 " + config.getProvider() + " API 返回 HTTP " + response.statusCode()
                            + "：" + response.body());
        }
    }

    /**
     * 从 OpenAI 兼容 API 响应中提取 content 字段值。
     *
     * <p>OpenAI 兼容响应格式示例：
     * <pre>{"choices":[{"message":{"content":"你好"}}],...}</pre>
     * 这里用简单字符串解析避免引入 JSON 解析依赖。
     */
    private String extractContentFromResponse(String body) {
        int contentIdx = body.indexOf("\"content\"");
        if (contentIdx < 0) {
            return "连接成功（响应未包含 content 字段）";
        }
        int start = body.indexOf('"', contentIdx + 9) + 1;
        int end = body.indexOf('"', start);
        if (start <= 0 || end <= start) {
            return "连接成功";
        }
        return body.substring(start, end);
    }

    /**
     * 将实体转换为脱敏响应 DTO（V1.8.0 目录入库：全部字段来自数据库行本身）。
     *
     * @param config 数据库配置实体（含展示元数据）
     */
    private LlmProviderResponse toResponse(LlmProviderConfig config) {
        LlmProviderResponse response = new LlmProviderResponse();
        response.setProvider(config.getProvider());
        response.setDisplayName(config.getDisplayName());
        response.setDefaultModel(config.getDefaultModel());
        response.setSupportedModels(config.getSupportedModels() != null ? config.getSupportedModels() : List.of());
        response.setBaseUrl(config.getBaseUrl());
        response.setEnabled(config.getEnabled());
        boolean hasKey = config.getApiKeyEncrypted() != null && config.getApiKeyEncrypted().length > 0;
        response.setHasApiKey(hasKey);
        // Key 唯一来源是数据库；hasKey=false 时前端展示"未配置"（keyless 供应商除外）
        response.setKeySource(hasKey ? "DATABASE" : "NONE");
        response.setKeyless(Boolean.TRUE.equals(config.getKeyless()));
        response.setCreatedAt(config.getCreatedAt());
        response.setUpdatedAt(config.getUpdatedAt());
        return response;
    }

}
