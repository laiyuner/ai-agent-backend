package com.agentforge.llm.service;

import com.agentforge.agent.mapper.AgentMapper;
import com.agentforge.common.BusinessException;
import com.agentforge.common.CryptoUtil;
import com.agentforge.common.ErrorCode;
import com.agentforge.llm.dto.LlmConnectionTestResult;
import com.agentforge.llm.dto.LlmProviderResponse;
import com.agentforge.llm.dto.UpdateLlmProviderRequest;
import com.agentforge.llm.entity.LlmProviderConfig;
import com.agentforge.llm.mapper.LlmProviderConfigMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * LlmProviderService 单元测试，使用 Mockito 模拟 Mapper 层。
 *
 * <p>测试维度：
 * <ul>
 *   <li>list()：脱敏查询，hasApiKey 正确映射</li>
 *   <li>update()：upsert 逻辑（已存在→更新，不存在→新建），API Key 加密存储</li>
 *   <li>testConnection()：配置不存在、禁用、未知供应商的错误场景</li>
 *   <li>getDecryptedApiKey()：解密正确性和异常处理</li>
 * </ul>
 *
 * <p>CryptoUtil 使用真实实例（不 mock），保证加密/解密逻辑被真实测试。
 */
@ExtendWith(MockitoExtension.class)
class LlmProviderServiceTest {

    /** 测试用 AES 密钥（32 字节） */
    private static final String TEST_KEY = "test-aes-key-must-be-32-chars-long!!";

    @Mock
    private LlmProviderConfigMapper llmProviderConfigMapper;

    @Mock
    private  AgentMapper agentMapper;

    private CryptoUtil cryptoUtil;

    private LlmProviderService llmProviderService;

    @BeforeEach
    void setUp() {
        cryptoUtil = new CryptoUtil(TEST_KEY);
        llmProviderService = new LlmProviderService(llmProviderConfigMapper,agentMapper, cryptoUtil);
    }

    // ============ list() 测试 ============

    @Test
    @DisplayName("list() 应返回脱敏列表，hasApiKey 正确映射")
    void list_shouldReturnSanitizedResponses() {
        LlmProviderConfig zhipu = buildConfig("zhipu", cryptoUtil.encrypt("sk-zhipu-key"), true);
        LlmProviderConfig deepseek = buildConfig("deepseek", null, false);
        when(llmProviderConfigMapper.findAll()).thenReturn(Arrays.asList(zhipu, deepseek));

        List<LlmProviderResponse> result = llmProviderService.list();

        assertEquals(2, result.size());

        LlmProviderResponse zhipuResp = result.get(0);
        assertEquals("zhipu", zhipuResp.getProvider());
        assertTrue(zhipuResp.getHasApiKey(), "zhipu 已配置 API Key，hasApiKey 应为 true");
        assertTrue(zhipuResp.getEnabled());

        LlmProviderResponse deepseekResp = result.get(1);
        assertEquals("deepseek", deepseekResp.getProvider());
        assertFalse(deepseekResp.getHasApiKey(), "deepseek 未配置 API Key，hasApiKey 应为 false");
        assertFalse(deepseekResp.getEnabled());
    }

    @Test
    @DisplayName("list() 空列表应返回空 List")
    void list_emptyResult_shouldReturnEmptyList() {
        when(llmProviderConfigMapper.findAll()).thenReturn(List.of());

        List<LlmProviderResponse> result = llmProviderService.list();

        assertTrue(result.isEmpty());
    }

    // ============ update() 测试 ============

    @Test
    @DisplayName("update() 已存在的供应商，更新 apiKey 应加密后调用 mapper.update")
    void update_existingProvider_updateApiKey_shouldEncryptAndCallUpdate() {
        String provider = "zhipu";
        when(llmProviderConfigMapper.existsByProvider(provider)).thenReturn(true);

        UpdateLlmProviderRequest request = new UpdateLlmProviderRequest();
        request.setApiKey("sk-new-key-12345");
        request.setBaseUrl("https://new.url.com");
        request.setEnabled(true);

        // 模拟更新后的配置
        LlmProviderConfig updated = buildConfig(provider, cryptoUtil.encrypt("sk-new-key-12345"), true);
        updated.setBaseUrl("https://new.url.com");
        when(llmProviderConfigMapper.findByProvider(provider)).thenReturn(updated);

        LlmProviderResponse response = llmProviderService.update(provider, request);

        // 验证 mapper.update 被调用
        verify(llmProviderConfigMapper).update(argThat(config ->
                config.getProvider().equals(provider)
                        && config.getApiKeyEncrypted() != null
                        && config.getApiKeyEncrypted().length > 0
                        && "https://new.url.com".equals(config.getBaseUrl())
                        && Boolean.TRUE.equals(config.getEnabled())));

        // 验证返回的脱敏响应
        assertEquals(provider, response.getProvider());
        assertTrue(response.getHasApiKey());
        assertEquals("https://new.url.com", response.getBaseUrl());
        assertTrue(response.getEnabled());

        // 验证加密后的 apiKey 可以解密回原文
        verify(llmProviderConfigMapper).update(argThat(config -> {
            String decrypted = cryptoUtil.decrypt(config.getApiKeyEncrypted());
            return "sk-new-key-12345".equals(decrypted);
        }));
    }

    @Test
    @DisplayName("update() 已存在的供应商，apiKey 为 null 时不更新 API Key")
    void update_existingProvider_nullApiKey_shouldNotUpdateApiKey() {
        String provider = "zhipu";
        when(llmProviderConfigMapper.existsByProvider(provider)).thenReturn(true);

        UpdateLlmProviderRequest request = new UpdateLlmProviderRequest();
        request.setEnabled(false);

        LlmProviderConfig updated = buildConfig(provider, cryptoUtil.encrypt("old-key"), false);
        when(llmProviderConfigMapper.findByProvider(provider)).thenReturn(updated);

        llmProviderService.update(provider, request);

        // 验证 mapper.update 被调用，但 apiKeyEncrypted 为 null（不更新）
        verify(llmProviderConfigMapper).update(argThat(config ->
                config.getApiKeyEncrypted() == null
                        && config.getEnabled().equals(false)));
    }

    @Test
    @DisplayName("update() 已存在的供应商，apiKey 为空字符串时不更新 API Key")
    void update_existingProvider_blankApiKey_shouldNotUpdateApiKey() {
        String provider = "zhipu";
        when(llmProviderConfigMapper.existsByProvider(provider)).thenReturn(true);

        UpdateLlmProviderRequest request = new UpdateLlmProviderRequest();
        request.setApiKey("");  // 空字符串
        request.setEnabled(true);

        LlmProviderConfig updated = buildConfig(provider, cryptoUtil.encrypt("old-key"), true);
        when(llmProviderConfigMapper.findByProvider(provider)).thenReturn(updated);

        llmProviderService.update(provider, request);

        // apiKey 为空字符串时不应更新 apiKeyEncrypted
        verify(llmProviderConfigMapper).update(argThat(config ->
                config.getApiKeyEncrypted() == null));
    }

    @Test
    @DisplayName("update() 新供应商，提供 apiKey 应调用 insert 新建")
    void update_newProvider_withApiKey_shouldCallInsert() {
        String provider = "deepseek";
        when(llmProviderConfigMapper.existsByProvider(provider)).thenReturn(false);

        UpdateLlmProviderRequest request = new UpdateLlmProviderRequest();
        request.setApiKey("sk-deepseek-new-key");
        request.setBaseUrl("https://api.deepseek.com");
        request.setEnabled(true);

        LlmProviderConfig inserted = buildConfig(provider, cryptoUtil.encrypt("sk-deepseek-new-key"), true);
        inserted.setBaseUrl("https://api.deepseek.com");
        when(llmProviderConfigMapper.findByProvider(provider)).thenReturn(inserted);

        LlmProviderResponse response = llmProviderService.update(provider, request);

        // 验证 insert 被调用
        verify(llmProviderConfigMapper).insert(argThat(config ->
                config.getProvider().equals(provider)
                        && config.getApiKeyEncrypted() != null
                        && "https://api.deepseek.com".equals(config.getBaseUrl())
                        && Boolean.TRUE.equals(config.getEnabled())));

        assertEquals(provider, response.getProvider());
        assertTrue(response.getHasApiKey());
    }

    @Test
    @DisplayName("update() 新供应商，未提供 apiKey 应抛出 PARAM_MISSING")
    void update_newProvider_withoutApiKey_shouldThrowParamMissing() {
        String provider = "new-provider";
        when(llmProviderConfigMapper.existsByProvider(provider)).thenReturn(false);

        UpdateLlmProviderRequest request = new UpdateLlmProviderRequest();
        request.setBaseUrl("https://some.url");
        // apiKey 为 null

        BusinessException ex = assertThrows(BusinessException.class,
                () -> llmProviderService.update(provider, request));
        assertEquals(ErrorCode.PARAM_MISSING, ex.getErrorCode());

        // 不应调用 insert 或 update
        verify(llmProviderConfigMapper, never()).insert(any());
        verify(llmProviderConfigMapper, never()).update(any());
    }

    @Test
    @DisplayName("update() 新供应商，enabled 为 null 时默认为 true")
    void update_newProvider_nullEnabled_shouldDefaultToTrue() {
        String provider = "new-provider";
        when(llmProviderConfigMapper.existsByProvider(provider)).thenReturn(false);

        UpdateLlmProviderRequest request = new UpdateLlmProviderRequest();
        request.setApiKey("sk-some-key");
        // enabled 为 null

        LlmProviderConfig inserted = buildConfig(provider, cryptoUtil.encrypt("sk-some-key"), true);
        when(llmProviderConfigMapper.findByProvider(provider)).thenReturn(inserted);

        llmProviderService.update(provider, request);

        verify(llmProviderConfigMapper).insert(argThat(config ->
                Boolean.TRUE.equals(config.getEnabled())));
    }

    // ============ testConnection() 测试 ============

    @Test
    @DisplayName("testConnection() 供应商不存在应抛出 LLM_PROVIDER_NOT_FOUND")
    void testConnection_providerNotFound_shouldThrowNotFound() {
        when(llmProviderConfigMapper.findByProvider("unknown")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> llmProviderService.testConnection("unknown"));
        assertEquals(ErrorCode.LLM_PROVIDER_NOT_FOUND, ex.getErrorCode());
    }

    @Test
    @DisplayName("testConnection() 供应商已禁用应返回失败结果")
    void testConnection_disabledProvider_shouldReturnFailure() {
        LlmProviderConfig config = buildConfig("zhipu", cryptoUtil.encrypt("sk-key"), false);
        when(llmProviderConfigMapper.findByProvider("zhipu")).thenReturn(config);

        LlmConnectionTestResult result = llmProviderService.testConnection("zhipu");

        assertFalse(result.getSuccess());
        assertTrue(result.getError().contains("禁用"));
    }

    @Test
    @DisplayName("testConnection() 未知供应商应返回失败结果")
    void testConnection_unknownProvider_shouldReturnFailure() {
        LlmProviderConfig config = buildConfig("unknown-provider", cryptoUtil.encrypt("sk-key"), true);
        when(llmProviderConfigMapper.findByProvider("unknown-provider")).thenReturn(config);

        LlmConnectionTestResult result = llmProviderService.testConnection("unknown-provider");

        assertFalse(result.getSuccess());
        assertTrue(result.getError().contains("暂不支持"));
    }

    // ============ getDecryptedApiKey() 测试 ============

    @Test
    @DisplayName("getDecryptedApiKey() 应返回解密后的明文")
    void getDecryptedApiKey_shouldReturnDecryptedKey() {
        String originalKey = "sk-original-api-key-xyz";
        LlmProviderConfig config = buildConfig("zhipu", cryptoUtil.encrypt(originalKey), true);
        when(llmProviderConfigMapper.findByProvider("zhipu")).thenReturn(config);

        String decrypted = llmProviderService.getDecryptedApiKey("zhipu");

        assertEquals(originalKey, decrypted);
    }

    @Test
    @DisplayName("getDecryptedApiKey() 供应商不存在应抛出 LLM_PROVIDER_NOT_FOUND")
    void getDecryptedApiKey_providerNotFound_shouldThrowNotFound() {
        when(llmProviderConfigMapper.findByProvider("missing")).thenReturn(null);

        BusinessException ex = assertThrows(BusinessException.class,
                () -> llmProviderService.getDecryptedApiKey("missing"));
        assertEquals(ErrorCode.LLM_PROVIDER_NOT_FOUND, ex.getErrorCode());
    }

    // ============ 辅助方法 ============

    /**
     * 构建测试用 LlmProviderConfig 实体。
     */
    private LlmProviderConfig buildConfig(String provider, byte[] apiKeyEncrypted, boolean enabled) {
        LlmProviderConfig config = new LlmProviderConfig();
        config.setId(1L);
        config.setProvider(provider);
        config.setApiKeyEncrypted(apiKeyEncrypted);
        config.setEnabled(enabled);
        config.setCreatedAt(OffsetDateTime.now());
        config.setUpdatedAt(OffsetDateTime.now());
        return config;
    }
}
