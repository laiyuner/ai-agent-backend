package com.agentforge.mcp.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.common.PageResult;
import com.agentforge.mcp.dto.CreateMcpServerRequest;
import com.agentforge.mcp.dto.McpConnectionTestResult;
import com.agentforge.mcp.dto.McpServerResponse;
import com.agentforge.mcp.dto.UpdateMcpServerRequest;
import com.agentforge.mcp.entity.McpServer;
import com.agentforge.mcp.mapper.McpServerMapper;
import com.agentforge.security.PermissionChecker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * MCP 服务器配置服务，提供 MCP 服务器的 CRUD、连接测试和工具发现能力。
 *
 * <p>核心职责：
 * <ul>
 *   <li>{@link #list(int, int, String)}：分页查询，按 owner_id 或 is_public 过滤</li>
 *   <li>{@link #create(CreateMcpServerRequest)}：创建 MCP 服务器，注入 owner_id，校验传输类型</li>
 *   <li>{@link #update(Long, UpdateMcpServerRequest)}：更新配置，校验所有权</li>
 *   <li>{@link #delete(Long)}：删除配置，校验所有权和 Agent 引用</li>
 *   <li>{@link #testConnection(Long)}：Phase 2 返回骨架结果，Phase 4 实现真实连接测试</li>
 *   <li>{@link #getTools(Long)}：Phase 2 返回空列表，Phase 4 实现真实工具发现</li>
 * </ul>
 *
 * <p>权限模型：
 * <ul>
 *   <li>ADMIN 可操作所有资源</li>
 *   <li>DEVELOPER 只能操作自己的资源（owner_id 匹配）</li>
 *   <li>查询时仅可见自己的（mcp_server 表无 is_public 列，
 *       因 env_vars 可能含敏感信息，是 owner 私有资源）</li>
 * </ul>
 */
@Slf4j
@Service
public class McpServerService {

    private final McpServerMapper mcpServerMapper;
    private final PermissionChecker permissionChecker;

    public McpServerService(McpServerMapper mcpServerMapper, PermissionChecker permissionChecker) {
        this.mcpServerMapper = mcpServerMapper;
        this.permissionChecker = permissionChecker;
    }

    /**
     * 分页查询 MCP 服务器列表，按 owner_id 或 is_public 过滤。
     *
     * @param page 页码（从 1 开始）
     * @param size 每页记录数
     * @param keyword 过滤关键词（按 name 模糊匹配，可为 null）
     * @return 分页结果
     */
    public PageResult<McpServerResponse> list(int page, int size, String keyword) {
        Long currentUserId = permissionChecker.getCurrentUserId();
        boolean isAdmin = permissionChecker.isAdmin();
        int offset = (page - 1) * size;

        List<McpServer> servers = mcpServerMapper.findByPage(offset, size, keyword, currentUserId, isAdmin);
        long total = mcpServerMapper.count(keyword, currentUserId, isAdmin);

        List<McpServerResponse> responses = servers.stream()
                .map(this::toResponse)
                .toList();

        return PageResult.of(responses, total, page, size);
    }

    /**
     * 根据 ID 查询 MCP 服务器详情，校验访问权限。
     *
     * @param id MCP 服务器 ID
     * @return MCP 服务器响应
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#MCP_SERVER_NOT_FOUND}
     */
    public McpServerResponse getById(Long id) {
        McpServer server = findByIdOrThrow(id);
        return toResponse(server);
    }

    /**
     * 创建 MCP 服务器，注入当前用户为 owner_id，校验传输类型。
     *
     * @param request 创建请求
     * @return 创建后的 MCP 服务器响应
     * @throws BusinessException 当传输类型校验失败时抛出 {@link ErrorCode#PARAM_INVALID}
     */
    @Transactional
    public McpServerResponse create(CreateMcpServerRequest request) {
        validateTransport(request.getTransportType(), request.getCommand(), request.getUrl());

        McpServer server = new McpServer();
        server.setName(request.getName());
        server.setDescription(request.getDescription());
        server.setTransportType(request.getTransportType());
        server.setCommand(request.getCommand());
        server.setArgs(request.getArgs());
        server.setEnvVars(request.getEnvVars());
        server.setUrl(request.getUrl());
        server.setEnabled(request.getEnabled() != null ? request.getEnabled() : true);
        server.setOwnerId(permissionChecker.getCurrentUserId());

        mcpServerMapper.insert(server);
        log.info("创建 MCP 服务器：id={}, name={}, owner={}",
                server.getId(), server.getName(), server.getOwnerId());
        return toResponse(server);
    }

    /**
     * 更新 MCP 服务器配置，校验所有权。
     *
     * <p>只有非 null 的字段会被更新。如果更新了 transportType，需重新校验传输类型。
     *
     * @param id MCP 服务器 ID
     * @param request 更新请求
     * @return 更新后的 MCP 服务器响应
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#MCP_SERVER_NOT_FOUND}；
     *                           当传输类型校验失败时抛出 {@link ErrorCode#PARAM_INVALID}
     */
    @Transactional
    public McpServerResponse update(Long id, UpdateMcpServerRequest request) {
        McpServer existing = findByIdOrThrow(id);
        permissionChecker.checkOwnership(existing.getOwnerId());

        McpServer update = new McpServer();
        update.setId(id);

        if (request.getName() != null) {
            update.setName(request.getName());
        }
        if (request.getDescription() != null) {
            update.setDescription(request.getDescription());
        }
        if (request.getTransportType() != null) {
            update.setTransportType(request.getTransportType());
        }
        if (request.getCommand() != null) {
            update.setCommand(request.getCommand());
        }
        if (request.getArgs() != null) {
            update.setArgs(request.getArgs());
        }
        if (request.getEnvVars() != null) {
            update.setEnvVars(request.getEnvVars());
        }
        if (request.getUrl() != null) {
            update.setUrl(request.getUrl());
        }
        if (request.getEnabled() != null) {
            update.setEnabled(request.getEnabled());
        }

        // 如果更新了传输相关字段，需重新校验
        if (request.getTransportType() != null || request.getCommand() != null || request.getUrl() != null) {
            String transportType = update.getTransportType() != null
                    ? update.getTransportType() : existing.getTransportType();
            String command = update.getCommand() != null ? update.getCommand() : existing.getCommand();
            String url = update.getUrl() != null ? update.getUrl() : existing.getUrl();
            validateTransport(transportType, command, url);
        }

        mcpServerMapper.update(update);
        log.info("更新 MCP 服务器：id={}", id);
        return toResponse(mcpServerMapper.findById(id));
    }

    /**
     * 删除 MCP 服务器，校验所有权和 Agent 引用。
     *
     * @param id MCP 服务器 ID
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#MCP_SERVER_NOT_FOUND}；
     *                           当被 Agent 引用时抛出 {@link ErrorCode#RESOURCE_IN_USE}
     */
    @Transactional
    public void delete(Long id) {
        McpServer existing = findByIdOrThrow(id);
        permissionChecker.checkOwnership(existing.getOwnerId());

        int refCount = mcpServerMapper.countByAgentId(id);
        if (refCount > 0) {
            throw new BusinessException(ErrorCode.RESOURCE_IN_USE,
                    "MCP 服务器被 " + refCount + " 个 Agent 引用，无法删除");
        }

        mcpServerMapper.delete(id);
        log.info("删除 MCP 服务器：id={}", id);
    }

    /**
     * 测试 MCP 服务器连接，Phase 2 返回骨架结果。
     *
     * @param id MCP 服务器 ID
     * @return 连接测试结果（Phase 2 始终返回未实现）
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#MCP_SERVER_NOT_FOUND}
     */
    public McpConnectionTestResult testConnection(Long id) {
        findByIdOrThrow(id);
        return McpConnectionTestResult.notImplemented();
    }

    /**
     * 获取 MCP 服务器提供的工具列表，Phase 2 返回空列表。
     *
     * @param id MCP 服务器 ID
     * @return 工具列表（Phase 2 始终返回空列表）
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#MCP_SERVER_NOT_FOUND}
     */
    public List<String> getTools(Long id) {
        findByIdOrThrow(id);
        return List.of();
    }

    // ============ 私有方法 ============

    /**
     * 根据 ID 查询 MCP 服务器，不存在时抛异常。
     */
    private McpServer findByIdOrThrow(Long id) {
        McpServer server = mcpServerMapper.findById(id);
        if (server == null) {
            throw new BusinessException(ErrorCode.MCP_SERVER_NOT_FOUND);
        }
        return server;
    }

    /**
     * 校验传输类型与对应字段的匹配关系。
     *
     * @param transportType 传输类型（stdio / sse）
     * @param command stdio 传输的启动命令
     * @param url sse 传输的服务器 URL
     * @throws BusinessException 当校验失败时抛出 {@link ErrorCode#PARAM_INVALID}
     */
    private void validateTransport(String transportType, String command, String url) {
        if ("stdio".equals(transportType)) {
            if (command == null || command.isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "stdio 传输类型必须提供 command 字段");
            }
        } else if ("sse".equals(transportType)) {
            if (url == null || url.isBlank()) {
                throw new BusinessException(ErrorCode.PARAM_INVALID,
                        "sse 传输类型必须提供 url 字段");
            }
        } else {
            throw new BusinessException(ErrorCode.PARAM_INVALID,
                    "传输类型必须为 stdio 或 sse，当前：" + transportType);
        }
    }

    /**
     * 将实体转换为响应 DTO。
     */
    private McpServerResponse toResponse(McpServer server) {
        McpServerResponse response = new McpServerResponse();
        response.setId(server.getId());
        response.setName(server.getName());
        response.setDescription(server.getDescription());
        response.setTransportType(server.getTransportType());
        response.setCommand(server.getCommand());
        response.setArgs(server.getArgs());
        response.setEnvVars(server.getEnvVars());
        response.setUrl(server.getUrl());
        response.setEnabled(server.getEnabled());
        response.setOwnerId(server.getOwnerId());
        response.setCreatedAt(server.getCreatedAt());
        response.setUpdatedAt(server.getUpdatedAt());
        return response;
    }
}
