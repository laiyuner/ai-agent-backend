package com.agentforge.agent.controller;

import com.agentforge.agent.dto.AgentResponse;
import com.agentforge.agent.dto.CloneAgentRequest;
import com.agentforge.agent.dto.CreateAgentRequest;
import com.agentforge.agent.dto.UpdateAgentRequest;
import com.agentforge.agent.service.AgentService;
import com.agentforge.common.ApiResponse;
import com.agentforge.common.PageResult;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Agent 配置管理 API，对应 /api/v1/agents 端点。
 *
 * <p>提供 Agent 的增删改查、克隆和工具查询接口。
 * Agent 是按用户隔离的资源（owner_id），用户只能操作自己创建的或公开的资源。
 *
 * <p>权限要求：
 * <ul>
 *   <li>GET /：需要 {@code agent:read} 权限（ADMIN/DEVELOPER/VIEWER 均有）</li>
 *   <li>GET /{id}：需要 {@code agent:read} 权限</li>
 *   <li>POST /：需要 {@code agent:create} 权限（ADMIN/DEVELOPER 有）</li>
 *   <li>PUT /{id}：需要 {@code agent:update} 权限（ADMIN/DEVELOPER 有），所有权在 Service 层校验</li>
 *   <li>DELETE /{id}：需要 {@code agent:delete} 权限（ADMIN/DEVELOPER 有），所有权在 Service 层校验</li>
 *   <li>POST /{id}/clone：需要 {@code agent:clone} 权限（ADMIN/DEVELOPER 有）</li>
 *   <li>GET /{id}/tools：需要 {@code agent:read} 权限</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/agents")
public class AgentController {

    private final AgentService agentService;

    public AgentController(AgentService agentService) {
        this.agentService = agentService;
    }

    /**
     * 分页查询 Agent 列表，需要 agent:read 权限。
     *
     * <p>返回结果按 owner_id 或 is_public 过滤：
     * <ul>
     *   <li>ADMIN：可见全部</li>
     *   <li>DEVELOPER/VIEWER：可见自己的 + 公开的（is_public=TRUE）</li>
     * </ul>
     *
     * <p>注意：列表查询不返回 mcpServers 关联（避免 N+1 查询），
     * 需要详情时通过 GET /{id} 获取。
     *
     * @param page 页码（从 1 开始，默认 1）
     * @param size 每页记录数（默认 10）
     * @param keyword 关键词（按 name 模糊匹配，可选）
     * @return 分页结果
     */
    @GetMapping
    @PreAuthorize("@permissionChecker.check('agent:read')")
    public ApiResponse<PageResult<AgentResponse>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.success(agentService.list(page, size, keyword));
    }

    /**
     * 根据 ID 查询 Agent 详情（含 MCP 关联），需要 agent:read 权限。
     *
     * @param id Agent ID
     * @return Agent 详情（含关联的 MCP 服务器列表）
     */
    @GetMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('agent:read')")
    public ApiResponse<AgentResponse> getById(@PathVariable Long id) {
        return ApiResponse.success(agentService.getById(id));
    }

    /**
     * 创建 Agent，需要 agent:create 权限。
     *
     * <p>创建时自动注入当前用户为 owner_id。如果请求中包含 mcpServers，
     * 会在 Agent 创建后建立关联（事务保证）。
     *
     * @param request 创建请求
     * @return 创建后的 Agent 详情（含 MCP 关联）
     */
    @PostMapping
    @PreAuthorize("@permissionChecker.check('agent:create')")
    public ApiResponse<AgentResponse> create(@Valid @RequestBody CreateAgentRequest request) {
        return ApiResponse.success(agentService.create(request));
    }

    /**
     * 更新 Agent 配置，需要 agent:update 权限。
     *
     * <p>所有字段为可选，只有非 null 的字段会被更新（PATCH 语义）。
     * mcpServers 字段为 null 时不更新关联；非 null 时全量替换关联。
     * 资源所有权在 Service 层校验。
     *
     * @param id Agent ID
     * @param request 更新请求
     * @return 更新后的 Agent 详情（含 MCP 关联）
     */
    @PutMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('agent:update')")
    public ApiResponse<AgentResponse> update(
            @PathVariable Long id,
            @Valid @RequestBody UpdateAgentRequest request) {
        return ApiResponse.success(agentService.update(id, request));
    }

    /**
     * 删除 Agent，需要 agent:delete 权限。
     *
     * <p>删除前会检查工作流引用：被工作流节点引用时拒绝删除。
     * agent_mcp 关联表通过 ON DELETE CASCADE 自动清理。
     * 资源所有权在 Service 层校验。
     *
     * @param id Agent ID
     * @return 无数据的成功响应
     */
    @DeleteMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('agent:delete')")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        agentService.delete(id);
        return ApiResponse.success();
    }

    /**
     * 克隆 Agent，需要 agent:clone 权限。
     *
     * <p>复制源 Agent 的全部配置和 MCP 关联，新 Agent 的 owner_id 为当前用户，
     * is_public=false（克隆的默认私有），name 由 request.newName 指定。
     *
     * @param id 源 Agent ID
     * @param request 克隆请求（包含 newName）
     * @return 克隆后的 Agent 详情（含 MCP 关联）
     */
    @PostMapping("/{id}/clone")
    @PreAuthorize("@permissionChecker.check('agent:clone')")
    public ApiResponse<AgentResponse> clone(
            @PathVariable Long id,
            @Valid @RequestBody CloneAgentRequest request) {
        return ApiResponse.success(agentService.clone(id, request));
    }

    /**
     * 获取 Agent 关联的所有 MCP 工具列表，需要 agent:read 权限。
     *
     * <p>Phase 2 返回空列表，Phase 4 实现真实的工具聚合。
     *
     * @param id Agent ID
     * @return 工具名称列表
     */
    @GetMapping("/{id}/tools")
    @PreAuthorize("@permissionChecker.check('agent:read')")
    public ApiResponse<List<String>> getTools(@PathVariable Long id) {
        return ApiResponse.success(agentService.getTools(id));
    }

    /**
     * 切换 Agent 的公开/私有可见性，需要 agent:update 权限。
     *
     * <p>可见性是访问控制元数据，不属于配置变更，任何状态下均可切换。
     *
     * <p>权限校验：
     * <ul>
     *   <li>权限码：agent:update（ADMIN/DEVELOPER 有）</li>
     *   <li>所有权：只有 owner 或 ADMIN 可切换（Service 层校验）</li>
     * </ul>
     *
     * @param id       Agent ID
     * @param isPublic true=公开（所有用户可见），false=私有（仅 owner 和 ADMIN 可见）
     * @return 更新后的 Agent 详情（含 MCP 关联）
     */
    @PatchMapping("/{id}/visibility")
    @PreAuthorize("@permissionChecker.check('agent:update')")
    public ApiResponse<AgentResponse> updateVisibility(
            @PathVariable Long id,
            @RequestParam boolean isPublic) {
        return ApiResponse.success(agentService.updateVisibility(id, isPublic));
    }
}
