package com.agentforge.agent.service;

import com.agentforge.agent.dto.AgentMcpRequest;
import com.agentforge.agent.dto.AgentMcpResponse;
import com.agentforge.agent.dto.AgentResponse;
import com.agentforge.agent.dto.CloneAgentRequest;
import com.agentforge.agent.dto.CreateAgentRequest;
import com.agentforge.agent.dto.UpdateAgentRequest;
import com.agentforge.agent.entity.Agent;
import com.agentforge.agent.entity.AgentMcp;
import com.agentforge.agent.mapper.AgentMapper;
import com.agentforge.agent.mapper.AgentMcpMapper;
import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.common.PageResult;
import com.agentforge.mcp.entity.McpServer;
import com.agentforge.mcp.mapper.McpServerMapper;
import com.agentforge.security.PermissionChecker;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Agent 配置服务，提供 Agent 的 CRUD、克隆和工具聚合能力。
 *
 * <p>核心职责：
 * <ul>
 *   <li>{@link #list(int, int, String)}：分页查询，按 owner_id 或 is_public 过滤</li>
 *   <li>{@link #create(CreateAgentRequest)}：创建 Agent + MCP 关联（事务）</li>
 *   <li>{@link #update(Long, UpdateAgentRequest)}：更新 Agent + 全量替换 MCP 关联（事务）</li>
 *   <li>{@link #delete(Long)}：删除 Agent（关联表级联删除）</li>
 *   <li>{@link #clone(Long, CloneAgentRequest)}：克隆 Agent 配置 + MCP 关联</li>
 *   <li>{@link #getTools(Long)}：聚合关联 MCP 的工具列表（Phase 2 返回骨架）</li>
 * </ul>
 *
 * <p>权限模型：
 * <ul>
 *   <li>ADMIN 可操作所有资源</li>
 *   <li>DEVELOPER 只能操作自己的资源（owner_id 匹配）</li>
 *   <li>查询时可见自己的 + 公开的（is_public=TRUE）资源</li>
 * </ul>
 *
 * <p>MCP 关联管理：
 * <ul>
 *   <li>创建时：保存 Agent 后批量插入关联</li>
 *   <li>更新时：mcpServers 非 null 时全量替换（先删后插）</li>
 *   <li>删除时：agent_mcp 通过 ON DELETE CASCADE 自动清理</li>
 *   <li>克隆时：复制 Agent 后批量插入关联（与源 Agent 相同的 mcpServerId）</li>
 * </ul>
 */
@Slf4j
@Service
public class AgentService {

    private final AgentMapper agentMapper;
    private final AgentMcpMapper agentMcpMapper;
    private final McpServerMapper mcpServerMapper;
    private final PermissionChecker permissionChecker;

    public AgentService(AgentMapper agentMapper,
                        AgentMcpMapper agentMcpMapper,
                        McpServerMapper mcpServerMapper,
                        PermissionChecker permissionChecker) {
        this.agentMapper = agentMapper;
        this.agentMcpMapper = agentMcpMapper;
        this.mcpServerMapper = mcpServerMapper;
        this.permissionChecker = permissionChecker;
    }

    /**
     * 分页查询 Agent 列表，按 owner_id 或 is_public 过滤。
     *
     * @param page 页码（从 1 开始）
     * @param size 每页记录数
     * @param keyword 过滤关键词（按 name 模糊匹配，可为 null）
     * @return 分页结果（不含 MCP 关联，避免 N+1 查询）
     */
    public PageResult<AgentResponse> list(int page, int size, String keyword) {
        Long currentUserId = permissionChecker.getCurrentUserId();
        boolean isAdmin = permissionChecker.isAdmin();
        int offset = (page - 1) * size;

        List<Agent> agents = agentMapper.findByPage(offset, size, keyword, currentUserId, isAdmin);
        long total = agentMapper.count(keyword, currentUserId, isAdmin);

        // 列表查询不填充 mcpServers，避免 N+1 查询；前端需要时通过 getById 获取详情
        List<AgentResponse> responses = agents.stream()
                .map(this::toResponseWithoutMcp)
                .toList();

        return PageResult.of(responses, total, page, size);
    }

    /**
     * 根据 ID 查询 Agent 详情（含 MCP 关联），校验访问权限。
     *
     * @param id Agent ID
     * @return Agent 详情（含 MCP 关联）
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#AGENT_NOT_FOUND}
     */
    public AgentResponse getById(Long id) {
        Agent agent = findByIdOrThrow(id);
        AgentResponse response = toResponseWithoutMcp(agent);
        response.setMcpServers(loadMcpAssociations(id));
        return response;
    }

    /**
     * 创建 Agent，保存 Agent 配置 + MCP 关联（事务）。
     *
     * @param request 创建请求
     * @return 创建后的 Agent 详情（含 MCP 关联）
     */
    @Transactional
    public AgentResponse create(CreateAgentRequest request) {
        Agent agent = new Agent();
        agent.setName(request.getName());
        agent.setDescription(request.getDescription());
        agent.setSystemPrompt(request.getSystemPrompt());
        agent.setLlmProvider(request.getLlmProvider());
        agent.setLlmModel(request.getLlmModel());
        agent.setLlmParams(request.getLlmParams() != null ? request.getLlmParams() : Map.of());
        agent.setAgentType(request.getAgentType() != null ? request.getAgentType() : "react");
        agent.setRetryCount(request.getRetryCount() != null ? request.getRetryCount() : 3);
        agent.setRetryBackoffMs(request.getRetryBackoffMs() != null ? request.getRetryBackoffMs() : 1000L);
        agent.setTimeoutMs(request.getTimeoutMs() != null ? request.getTimeoutMs() : 60000);
        agent.setIsPublic(request.getIsPublic() != null ? request.getIsPublic() : false);
        agent.setOwnerId(permissionChecker.getCurrentUserId());

        agentMapper.insert(agent);
        log.info("创建 Agent：id={}, name={}, owner={}",
                agent.getId(), agent.getName(), agent.getOwnerId());

        // 保存 MCP 关联
        if (request.getMcpServers() != null && !request.getMcpServers().isEmpty()) {
            validateAndSaveMcpAssociations(agent.getId(), request.getMcpServers());
        }

        AgentResponse response = toResponseWithoutMcp(agent);
        response.setMcpServers(loadMcpAssociations(agent.getId()));
        return response;
    }

    /**
     * 更新 Agent 配置 + 全量替换 MCP 关联（事务）。
     *
     * <p>只有非 null 的字段会被更新。{@code mcpServers} 字段为 null 时不更新关联；
     * 非 null 时（包括空列表）全量替换关联。
     *
     * @param id Agent ID
     * @param request 更新请求
     * @return 更新后的 Agent 详情（含 MCP 关联）
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#AGENT_NOT_FOUND}
     */
    @Transactional
    public AgentResponse update(Long id, UpdateAgentRequest request) {
        Agent existing = findByIdOrThrow(id);
        permissionChecker.checkOwnership(existing.getOwnerId());

        Agent update = new Agent();
        update.setId(id);

        if (request.getName() != null) {
            update.setName(request.getName());
        }
        if (request.getDescription() != null) {
            update.setDescription(request.getDescription());
        }
        if (request.getSystemPrompt() != null) {
            update.setSystemPrompt(request.getSystemPrompt());
        }
        if (request.getLlmProvider() != null) {
            update.setLlmProvider(request.getLlmProvider());
        }
        if (request.getLlmModel() != null) {
            update.setLlmModel(request.getLlmModel());
        }
        if (request.getLlmParams() != null) {
            update.setLlmParams(request.getLlmParams());
        }
        if (request.getAgentType() != null) {
            update.setAgentType(request.getAgentType());
        }
        if (request.getRetryCount() != null) {
            update.setRetryCount(request.getRetryCount());
        }
        if (request.getRetryBackoffMs() != null) {
            update.setRetryBackoffMs(request.getRetryBackoffMs());
        }
        if (request.getTimeoutMs() != null) {
            update.setTimeoutMs(request.getTimeoutMs());
        }
        if (request.getIsPublic() != null) {
            update.setIsPublic(request.getIsPublic());
        }

        agentMapper.update(update);
        log.info("更新 Agent：id={}", id);

        // mcpServers 非 null 时全量替换关联
        if (request.getMcpServers() != null) {
            agentMcpMapper.deleteByAgentId(id);
            if (!request.getMcpServers().isEmpty()) {
                validateAndSaveMcpAssociations(id, request.getMcpServers());
            }
        }

        Agent updated = agentMapper.findById(id);
        AgentResponse response = toResponseWithoutMcp(updated);
        response.setMcpServers(loadMcpAssociations(id));
        return response;
    }

    /**
     * 删除 Agent，校验所有权和工作流引用。
     *
     * <p>agent_mcp 关联表通过 ON DELETE CASCADE 自动清理。
     *
     * @param id Agent ID
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#AGENT_NOT_FOUND}；
     *                           被工作流节点引用时抛出 {@link ErrorCode#RESOURCE_IN_USE}
     */
    @Transactional
    public void delete(Long id) {
        Agent existing = findByIdOrThrow(id);
        permissionChecker.checkOwnership(existing.getOwnerId());

        int refCount = agentMapper.countByWorkflowNode(id);
        if (refCount > 0) {
            throw new BusinessException(ErrorCode.RESOURCE_IN_USE,
                    "Agent 被工作流节点引用，无法删除");
        }

        agentMapper.delete(id);
        log.info("删除 Agent：id={}", id);
    }

    /**
     * 克隆 Agent，复制配置 + MCP 关联，新 owner_id 为当前用户。
     *
     * <p>克隆后的 Agent：
     * <ul>
     *   <li>name 为 request.newName</li>
     *   <li>owner_id 为当前用户</li>
     *   <li>is_public=false（克隆的默认私有）</li>
     *   <li>其他配置和 MCP 关联与源 Agent 相同</li>
     * </ul>
     *
     * @param id 源 Agent ID
     * @param request 克隆请求
     * @return 克隆后的 Agent 详情（含 MCP 关联）
     * @throws BusinessException 当源 Agent 不存在时抛出 {@link ErrorCode#AGENT_NOT_FOUND}
     */
    @Transactional
    public AgentResponse clone(Long id, CloneAgentRequest request) {
        Agent source = findByIdOrThrow(id);

        Agent cloned = new Agent();
        cloned.setName(request.getNewName());
        cloned.setDescription(source.getDescription());
        cloned.setSystemPrompt(source.getSystemPrompt());
        cloned.setLlmProvider(source.getLlmProvider());
        cloned.setLlmModel(source.getLlmModel());
        cloned.setLlmParams(source.getLlmParams());
        cloned.setAgentType(source.getAgentType());
        cloned.setRetryCount(source.getRetryCount());
        cloned.setRetryBackoffMs(source.getRetryBackoffMs());
        cloned.setTimeoutMs(source.getTimeoutMs());
        cloned.setIsPublic(false); // 克隆的默认私有
        cloned.setOwnerId(permissionChecker.getCurrentUserId());

        agentMapper.insert(cloned);
        log.info("克隆 Agent：sourceId={}, newId={}, newName={}, owner={}",
                id, cloned.getId(), cloned.getName(), cloned.getOwnerId());

        // 复制 MCP 关联
        List<AgentMcp> sourceAssociations = agentMcpMapper.findByAgentId(id);
        if (!sourceAssociations.isEmpty()) {
            agentMcpMapper.batchInsert(cloned.getId(), sourceAssociations);
        }

        AgentResponse response = toResponseWithoutMcp(cloned);
        response.setMcpServers(loadMcpAssociations(cloned.getId()));
        return response;
    }

    /**
     * 获取 Agent 关联的所有 MCP 工具列表，Phase 2 返回骨架结果。
     *
     * <p>Phase 4 将实现真实的 MCP tools/list 调用，聚合所有关联 MCP 服务器的工具。
     *
     * @param id Agent ID
     * @return 工具名称列表（Phase 2 始终返回空列表）
     * @throws BusinessException 当 Agent 不存在时抛出 {@link ErrorCode#AGENT_NOT_FOUND}
     */
    public List<String> getTools(Long id) {
        findByIdOrThrow(id);
        return List.of();
    }

    /**
     * 切换 Agent 的公开/私有可见性（事务）。
     *
     * <p>可见性是资源的访问控制元数据，不属于配置变更。复用 {@link AgentMapper#update(Agent)}
     * 的动态 SQL，仅更新 is_public 字段，其他字段为 null 不更新。
     *
     * <p>权限要求：
     * <ul>
     *   <li>需要 {@code agent:update} 权限（Controller 层 @PreAuthorize 校验）</li>
     *   <li>资源所有权在 Service 层校验：只有 owner 或 ADMIN 可切换</li>
     * </ul>
     *
     * @param id       Agent ID
     * @param isPublic true=公开（所有用户可见），false=私有（仅 owner 和 ADMIN 可见）
     * @return 更新后的 Agent 详情（含 MCP 关联）
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#AGENT_NOT_FOUND}
     * @throws org.springframework.security.access.AccessDeniedException 当非 owner 且非 ADMIN 时抛出
     */
    @Transactional
    public AgentResponse updateVisibility(Long id, boolean isPublic) {
        Agent existing = findByIdOrThrow(id);
        permissionChecker.checkOwnership(existing.getOwnerId());

        // 仅更新 is_public 字段，复用动态 SQL（其他字段为 null 不更新）
        Agent update = new Agent();
        update.setId(id);
        update.setIsPublic(isPublic);
        agentMapper.update(update);
        log.info("更新 Agent 可见性：id={}, isPublic={}", id, isPublic);

        Agent updated = agentMapper.findById(id);
        AgentResponse response = toResponseWithoutMcp(updated);
        response.setMcpServers(loadMcpAssociations(id));
        return response;
    }

    // ============ 私有方法 ============

    /**
     * 根据 ID 查询 Agent，不存在时抛异常。
     */
    private Agent findByIdOrThrow(Long id) {
        Agent agent = agentMapper.findById(id);
        if (agent == null) {
            throw new BusinessException(ErrorCode.AGENT_NOT_FOUND);
        }
        return agent;
    }

    /**
     * 校验 MCP 服务器存在性并批量保存关联。
     *
     * <p>校验规则：
     * <ul>
     *   <li>MCP 服务器必须存在</li>
     *   <li>当前用户必须有权访问该 MCP 服务器（owner 或 ADMIN）</li>
     * </ul>
     *
     * @param agentId Agent ID
     * @param mcpRequests MCP 关联请求列表
     * @throws BusinessException 当 MCP 服务器不存在时抛出 {@link ErrorCode#MCP_SERVER_NOT_FOUND}
     */
    private void validateAndSaveMcpAssociations(Long agentId, List<AgentMcpRequest> mcpRequests) {
        List<AgentMcp> associations = new ArrayList<>();
        for (AgentMcpRequest req : mcpRequests) {
            McpServer mcpServer = mcpServerMapper.findById(req.getMcpServerId());
            if (mcpServer == null) {
                throw new BusinessException(ErrorCode.MCP_SERVER_NOT_FOUND,
                        "MCP 服务器不存在：id=" + req.getMcpServerId());
            }
            // 校验当前用户有权访问该 MCP 服务器
            permissionChecker.checkOwnership(mcpServer.getOwnerId());

            AgentMcp agentMcp = new AgentMcp();
            agentMcp.setAgentId(agentId);
            agentMcp.setMcpServerId(req.getMcpServerId());
            agentMcp.setEnabledTools(req.getEnabledTools() != null ? req.getEnabledTools() : List.of());
            associations.add(agentMcp);
        }
        if (!associations.isEmpty()) {
            agentMcpMapper.batchInsert(agentId, associations);
        }
    }

    /**
     * 加载 Agent 的 MCP 关联列表（联表查询填充 mcpServerName）。
     */
    private List<AgentMcpResponse> loadMcpAssociations(Long agentId) {
        List<AgentMcp> associations = agentMcpMapper.findByAgentId(agentId);
        return associations.stream()
                .map(this::toMcpResponse)
                .toList();
    }

    /**
     * 将 Agent 实体转换为响应 DTO（不填充 mcpServers）。
     */
    private AgentResponse toResponseWithoutMcp(Agent agent) {
        AgentResponse response = new AgentResponse();
        response.setId(agent.getId());
        response.setName(agent.getName());
        response.setDescription(agent.getDescription());
        response.setSystemPrompt(agent.getSystemPrompt());
        response.setLlmProvider(agent.getLlmProvider());
        response.setLlmModel(agent.getLlmModel());
        response.setLlmParams(agent.getLlmParams());
        response.setAgentType(agent.getAgentType());
        response.setRetryCount(agent.getRetryCount());
        response.setRetryBackoffMs(agent.getRetryBackoffMs());
        response.setTimeoutMs(agent.getTimeoutMs());
        response.setOwnerId(agent.getOwnerId());
        // 所有者显示名称：由 Mapper LEFT JOIN user_account 填充，供前端展示"创建人"
        response.setOwnerName(agent.getOwnerName());
        response.setIsPublic(agent.getIsPublic());
        response.setCreatedAt(agent.getCreatedAt());
        response.setUpdatedAt(agent.getUpdatedAt());
        return response;
    }

    /**
     * 将 AgentMcp 实体转换为响应 DTO。
     */
    private AgentMcpResponse toMcpResponse(AgentMcp agentMcp) {
        AgentMcpResponse response = new AgentMcpResponse();
        response.setMcpServerId(agentMcp.getMcpServerId());
        response.setMcpServerName(agentMcp.getMcpServerName());
        response.setEnabledTools(agentMcp.getEnabledTools());
        response.setCreatedAt(agentMcp.getCreatedAt());
        return response;
    }
}
