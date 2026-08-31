package com.agentforge.llm.controller;

import com.agentforge.common.ApiResponse;
import com.agentforge.llm.dto.LlmConnectionTestResult;
import com.agentforge.llm.dto.LlmProviderResponse;
import com.agentforge.llm.dto.UpdateLlmProviderRequest;
import com.agentforge.llm.service.LlmProviderService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * LLM 供应商配置管理 API，对应 /api/v1/llm-providers 端点。
 *
 * <p>提供供应商配置的查询、更新和连接测试能力。
 * API Key 加密存储，响应中只返回 {@code hasApiKey} 布尔值，不暴露原始凭证。
 *
 * <p>权限要求：
 * <ul>
 *   <li>GET /：需要 {@code llm_provider:read} 权限（ADMIN/DEVELOPER/VIEWER 均有）</li>
 *   <li>PUT /{provider}：需要 {@code llm_provider:update} 权限（仅 ADMIN 有）</li>
 *   <li>POST /{provider}/test：需要 {@code llm_provider:test} 权限（ADMIN/DEVELOPER 有）</li>
 * </ul>
 *
 * <p>注意：LLM 供应商配置是全局配置（非按用户隔离），不存在 owner_id 字段。
 */
@RestController
@RequestMapping("/api/v1/llm-providers")
public class LlmProviderController {

    private final LlmProviderService llmProviderService;

    public LlmProviderController(LlmProviderService llmProviderService) {
        this.llmProviderService = llmProviderService;
    }

    /**
     * 查询全部 LLM 供应商配置列表，需要 llm_provider:read 权限。
     *
     * @return 供应商配置列表（脱敏，不含原始 API Key）
     */
    @GetMapping
    @PreAuthorize("@permissionChecker.check('llm_provider:read')")
    public ApiResponse<List<LlmProviderResponse>> list() {
        return ApiResponse.success(llmProviderService.list());
    }

    /**
     * 更新或创建供应商配置，需要 llm_provider:update 权限。
     *
     * <p>upsert 语义：provider 已存在则更新非 null 字段，不存在则新建。
     * 新建时必须提供 apiKey。
     *
     * @param provider 供应商标识（如 zhipu、deepseek、openai）
     * @param request 更新请求
     * @return 更新后的配置（脱敏）
     */
    @PutMapping("/{provider}")
    @PreAuthorize("@permissionChecker.check('llm_provider:update')")
    public ApiResponse<LlmProviderResponse> update(
            @PathVariable String provider,
            @Valid @RequestBody UpdateLlmProviderRequest request) {
        return ApiResponse.success(llmProviderService.update(provider, request));
    }

    /**
     * 测试 LLM 连接，需要 llm_provider:test 权限。
     *
     * <p>使用配置中的 API Key 调用 LLM API，验证凭证和连接是否可用。
     * 当前仅支持智谱（zhipu）供应商的连接测试。
     *
     * @param provider 供应商标识
     * @return 连接测试结果（成功返回模型响应，失败返回错误信息）
     */
    @PostMapping("/{provider}/test")
    @PreAuthorize("@permissionChecker.check('llm_provider:test')")
    public ApiResponse<LlmConnectionTestResult> testConnection(@PathVariable String provider) {
        return ApiResponse.success(llmProviderService.testConnection(provider));
    }

    /**
     * 删除供应商配置，需要 llm_provider:update 权限。
     *
     * <p>删除语义：内置供应商删除后回到"未配置"状态（列表仍展示）；
     * 自定义供应商删除后从列表消失。若有 Agent 引用该供应商则拒绝删除。
     *
     * @param provider 供应商标识
     * @return 成功响应（无数据体）
     */
    @DeleteMapping("/{provider}")
    @PreAuthorize("@permissionChecker.check('llm_provider:update')")
    public ApiResponse<Void> delete(@PathVariable String provider) {
        llmProviderService.delete(provider);
        return ApiResponse.success(null);
    }
}
