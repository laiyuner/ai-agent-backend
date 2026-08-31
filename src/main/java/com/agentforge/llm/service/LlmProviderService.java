package com.agentforge.llm.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.CryptoUtil;
import com.agentforge.common.ErrorCode;
import com.agentforge.llm.dto.LlmConnectionTestResult;
import com.agentforge.llm.dto.LlmProviderResponse;
import com.agentforge.llm.dto.UpdateLlmProviderRequest;
import com.agentforge.llm.entity.LlmProviderConfig;
import com.agentforge.llm.mapper.LlmProviderConfigMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * LLM 供应商配置服务，提供配置查询、更新、连接测试和密钥解密能力。
 *
 * <p>核心职责：
 * <ul>
 *   <li>{@link #list()}：返回所有供应商配置（脱敏，不暴露原始 API Key）</li>
 *   <li>{@link #update(String, UpdateLlmProviderRequest)}：更新或创建供应商配置（upsert），
 *       API Key 通过 {@link CryptoUtil} 加密后存储</li>
 *   <li>{@link #testConnection(String)}：用 Java HttpClient 调用 LLM API 验证连接和凭证有效性</li>
 *   <li>{@link #getDecryptedApiKey(String)}：解密返回明文 API Key，供 Phase 3/4 的 Python Runtime 调用</li>
 * </ul>
 *
 * <p>安全说明：
 * <ul>
 *   <li>API Key 加密存储在 {@code llm_provider_config.api_key_encrypted}（BYTEA）</li>
 *   <li>接口返回时只暴露 {@code hasApiKey} 布尔值，绝不返回明文或密文</li>
 *   <li>连接测试时在内存中临时解密，不持久化明文</li>
 * </ul>
 */
@Slf4j
@Service
public class LlmProviderService {

    /** 智谱 GLM API 默认基础 URL */
    private static final String ZHIPU_DEFAULT_BASE_URL = "https://open.bigmodel.cn/api/paas/v4";

    /** 智谱 GLM 默认测试模型 */
    private static final String ZHIPU_TEST_MODEL = "glm-4-flash";

    /** 连接测试超时时间（秒） */
    private static final int CONNECTION_TEST_TIMEOUT_SECONDS = 15;

    private final LlmProviderConfigMapper llmProviderConfigMapper;
    private final CryptoUtil cryptoUtil;

    public LlmProviderService(LlmProviderConfigMapper llmProviderConfigMapper, CryptoUtil cryptoUtil) {
        this.llmProviderConfigMapper = llmProviderConfigMapper;
        this.cryptoUtil = cryptoUtil;
    }

    /**
     * 查询全部供应商配置列表，返回脱敏视图。
     *
     * <p>以 {@link LlmProviderCatalog} 内置目录为基底合并数据库配置：
     * <ul>
     *   <li>目录中的每个供应商必然出现一条记录（保证前端 LLM 供应商页和
     *       Agent 配置抽屉的可选列表非空，即使数据库从未配置过任何 Key）</li>
     *   <li>数据库有记录时覆盖目录的 baseUrl/enabled 等运行属性，并标记 keySource=DATABASE</li>
     *   <li>数据库无记录时 keySource=NONE，前端展示"未配置密钥"状态</li>
     * </ul>
     *
     * <p>另：数据库中存在、但不在目录内的供应商记录也会追加返回（防止目录收缩时
     * 已配置的数据在页面上"消失"导致无法管理），但其执行会因 Python Runtime 不支持而失败。
     *
     * @return 供应商配置响应列表（不含原始 API Key），目录部分按内置展示序排列
     */
    public List<LlmProviderResponse> list() {
        Map<String, LlmProviderConfig> dbConfigs = llmProviderConfigMapper.findAll().stream()
                .collect(Collectors.toMap(LlmProviderConfig::getProvider, c -> c, (a, b) -> a));

        List<LlmProviderResponse> result = new ArrayList<>();
        for (LlmProviderCatalog.CatalogEntry entry : LlmProviderCatalog.all()) {
            LlmProviderConfig dbConfig = dbConfigs.get(entry.provider());
            if (dbConfig != null) {
                result.add(toResponse(dbConfig, entry));
                dbConfigs.remove(entry.provider());
            } else {
                // 目录基底占位：数据库未配置，keySource=NONE
                result.add(toCatalogOnlyResponse(entry));
            }
        }
        // 数据库中存在但不在目录内的历史记录，追加返回以便页面可管理
        dbConfigs.values().forEach(c -> result.add(toResponse(c, null)));
        return result;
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
            } else {
                // 路线 B（配置显式化）：baseUrl 未提交且库中现值为空时，把目录默认值落库。
                // 执行引擎不做运行时默认值解析，因此默认 Base URL 必须在保存时持久化进数据库
                LlmProviderConfig existing = llmProviderConfigMapper.findByProvider(normalizedProvider);
                if (existing != null && (existing.getBaseUrl() == null || existing.getBaseUrl().isBlank())) {
                    LlmProviderCatalog.find(normalizedProvider)
                            .ifPresent(entry -> updateConfig.setBaseUrl(entry.baseUrl()));
                }
            }

            // enabled 非空时更新
            if (request.getEnabled() != null) {
                updateConfig.setEnabled(request.getEnabled());
            }

            llmProviderConfigMapper.update(updateConfig);
            log.info("更新 LLM 供应商配置：provider={}, updateApiKey={}, updateBaseUrl={}, updateEnabled={}",
                    normalizedProvider, request.getApiKey() != null, request.getBaseUrl() != null, request.getEnabled());
        } else {
            // 新建配置：必须提供 apiKey
            if (request.getApiKey() == null || request.getApiKey().isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_MISSING,
                        "新建供应商配置 " + normalizedProvider + " 必须提供 apiKey");
            }

            LlmProviderConfig newConfig = new LlmProviderConfig();
            newConfig.setProvider(normalizedProvider);
            newConfig.setApiKeyEncrypted(cryptoUtil.encrypt(request.getApiKey()));

            // 路线 B：新建时未自定义 baseUrl 则落库目录默认值（执行引擎只读库、无运行时兜底）
            String baseUrl = request.getBaseUrl();
            if (baseUrl == null || baseUrl.isBlank()) {
                baseUrl = LlmProviderCatalog.find(normalizedProvider)
                        .map(LlmProviderCatalog.CatalogEntry::baseUrl)
                        .orElse(null);
            }
            newConfig.setBaseUrl(baseUrl);
            newConfig.setEnabled(request.getEnabled() != null ? request.getEnabled() : true);

            llmProviderConfigMapper.insert(newConfig);
            log.info("新建 LLM 供应商配置：provider={}", normalizedProvider);
        }

        // 返回更新后的配置
        LlmProviderConfig updated = llmProviderConfigMapper.findByProvider(normalizedProvider);
        return toResponse(updated);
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

        // 解密 API Key
        String apiKey;
        try {
            apiKey = cryptoUtil.decrypt(config.getApiKeyEncrypted());
        } catch (BusinessException e) {
            return LlmConnectionTestResult.failure("API Key 解密失败：" + e.getMessage(), 0L);
        }

        long startTime = System.currentTimeMillis();
        try {
            String response = doTestConnection(provider, config.getBaseUrl(), apiKey);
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
     * 执行实际的 LLM API 调用。
     *
     * <p>根据 provider 选择对应的 API 端点和请求格式：
     * <ul>
     *   <li>zhipu：调用智谱 GLM chat/completions 接口</li>
     *   <li>其他：返回 "暂不支持" 错误</li>
     * </ul>
     */
    private String doTestConnection(String provider, String baseUrl, String apiKey) throws Exception {
        if ("zhipu".equalsIgnoreCase(provider)) {
            return testZhipuConnection(baseUrl, apiKey);
        }
        throw new BusinessException(ErrorCode.LLM_CONNECTION_ERROR,
                "暂不支持 " + provider + " 的连接测试，当前仅支持 zhipu");
    }

    /**
     * 测试智谱 GLM API 连接。
     *
     * <p>调用 chat/completions 接口，发送最小请求验证 API Key 有效性。
     */
    private String testZhipuConnection(String baseUrl, String apiKey) throws Exception {
        String url = (baseUrl != null && !baseUrl.isBlank())
                ? baseUrl.replaceAll("/$", "") + "/chat/completions"
                : ZHIPU_DEFAULT_BASE_URL + "/chat/completions";

        // 最小请求体：发送 "hi"，max_tokens=1，只验证连接和凭证
        String requestBody = String.format(
                "{\"model\":\"%s\",\"messages\":[{\"role\":\"user\",\"content\":\"hi\"}],\"max_tokens\":1}",
                ZHIPU_TEST_MODEL);

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(CONNECTION_TEST_TIMEOUT_SECONDS))
                .build();

        HttpRequest httpRequest = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + apiKey)
                .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                .timeout(Duration.ofSeconds(CONNECTION_TEST_TIMEOUT_SECONDS))
                .build();

        HttpResponse<String> response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            // 解析响应中的 content 字段
            String body = response.body();
            // 简单提取模型返回内容，避免引入完整 JSON 解析依赖
            return extractContentFromZhipuResponse(body);
        } else {
            throw new BusinessException(ErrorCode.LLM_CONNECTION_ERROR,
                    "智谱 API 返回 HTTP " + response.statusCode() + "：" + response.body());
        }
    }

    /**
     * 从智谱 API 响应中提取 content 字段值。
     *
     * <p>智谱响应格式示例：
     * <pre>{"choices":[{"message":{"content":"你好"}}],...}</pre>
     * 这里用简单字符串解析避免引入 JSON 解析依赖。
     */
    private String extractContentFromZhipuResponse(String body) {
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
     * 将实体转换为脱敏响应 DTO（目录信息缺失时的降级版本，目录字段为空）。
     */
    private LlmProviderResponse toResponse(LlmProviderConfig config) {
        return toResponse(config, null);
    }

    /**
     * 将实体 + 目录条目合并为脱敏响应 DTO。
     *
     * @param config 数据库配置实体（提供 baseUrl/enabled/hasApiKey/时间戳）
     * @param entry  目录条目（提供 displayName/defaultModel/supportedModels），可为 null
     */
    private LlmProviderResponse toResponse(LlmProviderConfig config, LlmProviderCatalog.CatalogEntry entry) {
        LlmProviderResponse response = new LlmProviderResponse();
        response.setProvider(config.getProvider());
        if (entry != null) {
            response.setDisplayName(entry.displayName());
            response.setDefaultModel(entry.defaultModel());
            response.setSupportedModels(entry.supportedModels());
        }
        response.setBaseUrl(config.getBaseUrl());
        response.setEnabled(config.getEnabled());
        boolean hasKey = config.getApiKeyEncrypted() != null && config.getApiKeyEncrypted().length > 0;
        response.setHasApiKey(hasKey);
        // Key 唯一来源是数据库；hasKey=false 时前端展示"未配置"
        response.setKeySource(hasKey ? "DATABASE" : "NONE");
        response.setCreatedAt(config.getCreatedAt());
        response.setUpdatedAt(config.getUpdatedAt());
        return response;
    }

    /**
     * 构建目录基底的占位响应（数据库无记录的供应商）。
     *
     * @param entry 目录条目
     * @return keySource=NONE 的占位响应，运行属性取目录默认值
     */
    private LlmProviderResponse toCatalogOnlyResponse(LlmProviderCatalog.CatalogEntry entry) {
        LlmProviderResponse response = new LlmProviderResponse();
        response.setProvider(entry.provider());
        response.setDisplayName(entry.displayName());
        response.setBaseUrl(entry.baseUrl());
        response.setDefaultModel(entry.defaultModel());
        response.setSupportedModels(entry.supportedModels());
        response.setEnabled(true);
        response.setHasApiKey(false);
        response.setKeySource("NONE");
        return response;
    }
}
