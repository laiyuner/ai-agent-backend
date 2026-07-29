package com.agentforge.mcp.controller;

import com.agentforge.common.ApiResponse;
import com.agentforge.common.PageResult;
import com.agentforge.mcp.dto.CreateMcpServerRequest;
import com.agentforge.mcp.dto.McpConnectionTestResult;
import com.agentforge.mcp.dto.McpServerResponse;
import com.agentforge.mcp.dto.UpdateMcpServerRequest;
import com.agentforge.mcp.service.McpServerService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * MCP 服务器配置管理 API，对应 /api/v1/mcp-servers 端点。
 *
 * <p>提供 MCP 服务器的增删改查、连接测试和工具发现接口。
 * MCP 服务器是按用户隔离的资源（owner_id），用户只能操作自己创建的或公开的资源。
 *
 * <p>权限要求：
 * <ul>
 *   <li>GET /：需要 {@code mcp_server:read} 权限（ADMIN/DEVELOPER/VIEWER 均有）</li>
 *   <li>GET /{id}：需要 {@code mcp_server:read} 权限</li>
 *   <li>POST /：需要 {@code mcp_server:create} 权限（ADMIN/DEVELOPER 有）</li>
 *   <li>PUT /{id}：需要 {@code mcp_server:update} 权限（ADMIN/DEVELOPER 有），且资源所有权在 Service 层校验</li>
 *   <li>DELETE /{id}：需要 {@code mcp_server:delete} 权限（ADMIN/DEVELOPER 有），且资源所有权在 Service 层校验</li>
 *   <li>POST /{id}/test：需要 {@code mcp_server:test} 权限（ADMIN/DEVELOPER 有）</li>
 *   <li>GET /{id}/tools：需要 {@code mcp_server:read} 权限</li>
 * </ul>
 *
 * <p>注意：env_vars 字段可能包含敏感值（如 API Key），通过权限码控制访问。
 */
@RestController
@RequestMapping("/api/v1/mcp-servers")
public class McpServerController {

    private final McpServerService mcpServerService;

    public McpServerController(McpServerService mcpServerService) {
        this.mcpServerService = mcpServerService;
    }

    /**
     * 分页查询 MCP 服务器列表，需要 mcp_server:read 权限。
     *
     * <p>返回结果按 owner_id 过滤：
     * <ul>
     *   <li>ADMIN：可见全部</li>
     *   <li>DEVELOPER/VIEWER：仅可见自己创建的（mcp_server 表无 is_public 列，
     *       因 env_vars 可能含敏感信息如 API Key，是 owner 私有资源）</li>
     * </ul>
     *
     * @param page 页码（从 1 开始，默认 1）
     * @param size 每页记录数（默认 10）
     * @param keyword 关键词（按 name 模糊匹配，可选）
     * @return 分页结果
     */
    @GetMapping
    @PreAuthorize("@permissionChecker.check('mcp_server:read')")
    public ApiResponse<PageResult<McpServerResponse>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.success(mcpServerService.list(page, size, keyword));
    }

    /**
     * 根据 ID 查询 MCP 服务器详情，需要 mcp_server:read 权限。
     *
     * @param id MCP 服务器 ID
     * @return MCP 服务器详情
     */
    @GetMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('mcp_server:read')")
    public ApiResponse<McpServerResponse> getById(@PathVariable Long id) {
        return ApiResponse.success(mcpServerService.getById(id));
    }

    /**
     * 创建 MCP 服务器，需要 mcp_server:create 权限。
     *
     * <p>创建时自动注入当前用户为 owner_id。传输类型校验规则：
     * <ul>
     *   <li>{@code stdio}：必须提供 command</li>
     *   <li>{@code sse}：必须提供 url</li>
     * </ul>
     *
     * @param request 创建请求
     * @return 创建后的 MCP 服务器详情
     */
    @PostMapping
    @PreAuthorize("@permissionChecker.check('mcp_server:create')")
    public ApiResponse<McpServerResponse> create(@Valid @RequestBody CreateMcpServerRequest request) {
        return ApiResponse.success(mcpServerService.create(request));
    }

    /**
     * 更新 MCP 服务器配置，需要 mcp_server:update 权限。
     *
     * <p>所有字段为可选，只有非 null 的字段会被更新（PATCH 语义）。
     * 资源所有权在 Service 层校验（非 owner 且非 ADMIN 拒绝访问）。
     *
     * @param id MCP 服务器 ID
     * @param request 更新请求
     * @return 更新后的 MCP 服务器详情
     */
    @PutMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('mcp_server:update')")
    public ApiResponse<McpServerResponse> update(
            @PathVariable Long id,
            @Valid @RequestBody UpdateMcpServerRequest request) {
        return ApiResponse.success(mcpServerService.update(id, request));
    }

    /**
     * 删除 MCP 服务器，需要 mcp_server:delete 权限。
     *
     * <p>删除前会检查 Agent 引用：被 Agent 引用时拒绝删除，返回 RESOURCE_IN_USE 错误。
     * 资源所有权在 Service 层校验。
     *
     * @param id MCP 服务器 ID
     * @return 无数据的成功响应
     */
    @DeleteMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('mcp_server:delete')")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        mcpServerService.delete(id);
        return ApiResponse.success();
    }

    /**
     * 测试 MCP 服务器连接，需要 mcp_server:test 权限。
     *
     * <p>Phase 2 返回骨架响应（connected=false），Phase 4 实现真实的 MCP 协议连接测试。
     *
     * @param id MCP 服务器 ID
     * @return 连接测试结果
     */
    @PostMapping("/{id}/test")
    @PreAuthorize("@permissionChecker.check('mcp_server:test')")
    public ApiResponse<McpConnectionTestResult> testConnection(@PathVariable Long id) {
        return ApiResponse.success(mcpServerService.testConnection(id));
    }

    /**
     * 获取 MCP 服务器提供的工具列表，需要 mcp_server:read 权限。
     *
     * <p>Phase 2 返回空列表，Phase 4 实现真实的 MCP tools/list 调用。
     *
     * @param id MCP 服务器 ID
     * @return 工具名称列表
     */
    @GetMapping("/{id}/tools")
    @PreAuthorize("@permissionChecker.check('mcp_server:read')")
    public ApiResponse<List<String>> getTools(@PathVariable Long id) {
        return ApiResponse.success(mcpServerService.getTools(id));
    }
}
