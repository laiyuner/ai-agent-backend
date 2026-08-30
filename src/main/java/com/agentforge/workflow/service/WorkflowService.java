package com.agentforge.workflow.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.common.PageResult;
import com.agentforge.security.PermissionChecker;
import com.agentforge.workflow.dto.CloneWorkflowRequest;
import com.agentforge.workflow.dto.CreateWorkflowRequest;
import com.agentforge.workflow.dto.UpdateWorkflowRequest;
import com.agentforge.workflow.dto.ValidateWorkflowRequest;
import com.agentforge.workflow.dto.ValidationResult;
import com.agentforge.workflow.dto.WorkflowEdgeRequest;
import com.agentforge.workflow.dto.WorkflowEdgeResponse;
import com.agentforge.workflow.dto.WorkflowNodeRequest;
import com.agentforge.workflow.dto.WorkflowNodeResponse;
import com.agentforge.workflow.dto.WorkflowResponse;
import com.agentforge.workflow.entity.Workflow;
import com.agentforge.workflow.entity.WorkflowEdge;
import com.agentforge.workflow.entity.WorkflowNode;
import com.agentforge.workflow.mapper.WorkflowEdgeMapper;
import com.agentforge.workflow.mapper.WorkflowMapper;
import com.agentforge.workflow.mapper.WorkflowNodeMapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

/**
 * 工作流配置服务，提供工作流的 CRUD、DAG 校验、发布和克隆能力。
 *
 * <p>核心职责：
 * <ul>
 *   <li>{@link #list(int, int, String)}：分页查询</li>
 *   <li>{@link #create(CreateWorkflowRequest)}：创建工作流 + 节点 + 边（事务）</li>
 *   <li>{@link #getById(Long)}：查询详情（含节点和边）</li>
 *   <li>{@link #update(Long, UpdateWorkflowRequest)}：更新工作流 + 全量替换节点/边（事务）</li>
 *   <li>{@link #delete(Long)}：删除工作流（级联删除节点和边）</li>
 *   <li>{@link #validate(ValidateWorkflowRequest)}：DAG 校验（Kahn 拓扑排序）</li>
 *   <li>{@link #publish(Long)}：发布工作流（先校验 DAG，再更新状态）</li>
 *   <li>{@link #clone(Long, CloneWorkflowRequest)}：克隆工作流 + 节点 + 边</li>
 * </ul>
 *
 * <p>状态机：
 * <ul>
 *   <li>DRAFT → PUBLISHED：通过 publish() 发布，version 递增</li>
 *   <li>PUBLISHED → ARCHIVED：通过归档操作（暂未实现）</li>
 *   <li>ARCHIVED → DRAFT：通过重新编辑（暂未实现）</li>
 *   <li>只有 DRAFT 状态可更新内容</li>
 * </ul>
 */
@Slf4j
@Service
public class WorkflowService {

    private final WorkflowMapper workflowMapper;
    private final WorkflowNodeMapper workflowNodeMapper;
    private final WorkflowEdgeMapper workflowEdgeMapper;
    private final PermissionChecker permissionChecker;

    public WorkflowService(WorkflowMapper workflowMapper,
                           WorkflowNodeMapper workflowNodeMapper,
                           WorkflowEdgeMapper workflowEdgeMapper,
                           PermissionChecker permissionChecker) {
        this.workflowMapper = workflowMapper;
        this.workflowNodeMapper = workflowNodeMapper;
        this.workflowEdgeMapper = workflowEdgeMapper;
        this.permissionChecker = permissionChecker;
    }

    /**
     * 分页查询工作流列表。
     *
     * @param page 页码（从 1 开始）
     * @param size 每页记录数
     * @param keyword 过滤关键词
     * @return 分页结果（不含节点和边，避免 N+1 查询）
     */
    public PageResult<WorkflowResponse> list(int page, int size, String keyword) {
        Long currentUserId = permissionChecker.getCurrentUserId();
        boolean isAdmin = permissionChecker.isAdmin();
        int offset = (page - 1) * size;

        List<Workflow> workflows = workflowMapper.findByPage(offset, size, keyword, currentUserId, isAdmin);
        long total = workflowMapper.count(keyword, currentUserId, isAdmin);

        List<WorkflowResponse> responses = workflows.stream()
                .map(this::toResponseWithoutGraph)
                .toList();

        return PageResult.of(responses, total, page, size);
    }

    /**
     * 根据 ID 查询工作流详情（含节点和边）。
     *
     * @param id 工作流 ID
     * @return 工作流详情
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#WORKFLOW_NOT_FOUND}
     */
    public WorkflowResponse getById(Long id) {
        Workflow workflow = findByIdOrThrow(id);
        return toResponseWithGraph(workflow);
    }

    /**
     * 创建工作流 + 节点 + 边（事务）。
     *
     * @param request 创建请求
     * @return 创建后的工作流详情
     */
    @Transactional
    public WorkflowResponse create(CreateWorkflowRequest request) {
        Workflow workflow = new Workflow();
        workflow.setName(request.getName());
        workflow.setDescription(request.getDescription());
        workflow.setStatus("DRAFT");
        workflow.setVersion(1);
        workflow.setIsPublic(request.getIsPublic() != null ? request.getIsPublic() : false);
        workflow.setOwnerId(permissionChecker.getCurrentUserId());

        workflowMapper.insert(workflow);
        log.info("创建工作流：id={}, name={}, owner={}",
                workflow.getId(), workflow.getName(), workflow.getOwnerId());

        // 保存节点和边
        if (request.getNodes() != null && !request.getNodes().isEmpty()) {
            saveNodes(workflow.getId(), request.getNodes());
        }
        if (request.getEdges() != null && !request.getEdges().isEmpty()) {
            saveEdges(workflow.getId(), request.getEdges());
        }

        return toResponseWithGraph(workflow);
    }

    /**
     * 更新工作流 + 全量替换节点/边（事务）。
     *
     * <p>只有 DRAFT 状态的工作流可以更新。
     * nodes/edges 为 null 时不更新；非 null 时全量替换。
     *
     * @param id 工作流 ID
     * @param request 更新请求
     * @return 更新后的工作流详情
     * @throws BusinessException 当资源不存在、状态不允许更新时抛出对应错误码
     */
    @Transactional
    public WorkflowResponse update(Long id, UpdateWorkflowRequest request) {
        Workflow existing = findByIdOrThrow(id);
        permissionChecker.checkOwnership(existing.getOwnerId());

        if (!"DRAFT".equals(existing.getStatus())) {
            throw new BusinessException(ErrorCode.WORKFLOW_STATUS_NOT_ALLOWED,
                    "只有 DRAFT 状态的工作流可以更新，当前状态：" + existing.getStatus());
        }

        Workflow update = new Workflow();
        update.setId(id);
        if (request.getName() != null) {
            update.setName(request.getName());
        }
        if (request.getDescription() != null) {
            update.setDescription(request.getDescription());
        }
        if (request.getIsPublic() != null) {
            update.setIsPublic(request.getIsPublic());
        }
        workflowMapper.update(update);
        log.info("更新工作流：id={}", id);

        // 全量替换节点
        if (request.getNodes() != null) {
            workflowNodeMapper.deleteByWorkflowId(id);
            if (!request.getNodes().isEmpty()) {
                saveNodes(id, request.getNodes());
            }
        }

        // 全量替换边
        if (request.getEdges() != null) {
            workflowEdgeMapper.deleteByWorkflowId(id);
            if (!request.getEdges().isEmpty()) {
                saveEdges(id, request.getEdges());
            }
        }

        Workflow updated = workflowMapper.findById(id);
        return toResponseWithGraph(updated);
    }

    /**
     * 删除工作流，级联删除节点和边。
     *
     * @param id 工作流 ID
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#WORKFLOW_NOT_FOUND}
     */
    @Transactional
    public void delete(Long id) {
        Workflow existing = findByIdOrThrow(id);
        permissionChecker.checkOwnership(existing.getOwnerId());

        workflowMapper.delete(id);
        log.info("删除工作流：id={}", id);
    }

    /**
     * DAG 校验，不依赖已保存的工作流，直接校验传入的节点和边。
     *
     * @param request 校验请求
     * @return 校验结果
     */
    public ValidationResult validate(ValidateWorkflowRequest request) {
        List<String> errors = DagValidator.validate(request.getNodes(), request.getEdges());
        if (errors.isEmpty()) {
            return ValidationResult.success();
        }
        return ValidationResult.failure(errors);
    }

    /**
     * 发布工作流，先校验 DAG，通过后更新状态为 PUBLISHED 并递增版本号。
     *
     * @param id 工作流 ID
     * @return 发布后的工作流详情
     * @throws BusinessException 当资源不存在、DAG 校验失败、状态不允许时抛出对应错误码
     */
    @Transactional
    public WorkflowResponse publish(Long id) {
        Workflow existing = findByIdOrThrow(id);
        permissionChecker.checkOwnership(existing.getOwnerId());

        if ("PUBLISHED".equals(existing.getStatus())) {
            throw new BusinessException(ErrorCode.WORKFLOW_STATUS_NOT_ALLOWED,
                    "工作流已经是 PUBLISHED 状态");
        }

        // 加载节点和边进行 DAG 校验
        List<WorkflowNode> nodes = workflowNodeMapper.findByWorkflowId(id);
        List<WorkflowEdge> edges = workflowEdgeMapper.findByWorkflowId(id);

        // 转换为 DTO 进行校验
        List<WorkflowNodeRequest> nodeRequests = nodes.stream()
                .map(this::toNodeRequest)
                .toList();
        List<WorkflowEdgeRequest> edgeRequests = edges.stream()
                .map(this::toEdgeRequest)
                .toList();

        List<String> errors = DagValidator.validate(nodeRequests, edgeRequests);
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.WORKFLOW_VALIDATION_FAILED,
                    "DAG 校验失败：" + String.join("; ", errors));
        }

        int newVersion = existing.getVersion() + 1;
        workflowMapper.updateStatus(id, "PUBLISHED", newVersion);
        log.info("发布工作流：id={}, version={}", id, newVersion);

        Workflow updated = workflowMapper.findById(id);
        return toResponseWithGraph(updated);
    }

    /**
     * 下线工作流，将 PUBLISHED 状态切换回 DRAFT，允许重新编辑。
     *
     * <p>不递减版本号（保留发布历史）。只有 PUBLISHED 状态可以下线。
     *
     * @param id 工作流 ID
     * @return 下线后的工作流详情
     * @throws BusinessException 当资源不存在、状态不允许时抛出对应错误码
     */
    @Transactional
    public WorkflowResponse unpublish(Long id) {
        Workflow existing = findByIdOrThrow(id);
        permissionChecker.checkOwnership(existing.getOwnerId());

        if (!"PUBLISHED".equals(existing.getStatus())) {
            throw new BusinessException(ErrorCode.WORKFLOW_STATUS_NOT_ALLOWED,
                    "工作流当前状态：" + existing.getStatus() + "，只有 PUBLISHED 状态可以下线");
        }

        // 下线保持版本号不变，仅切换状态
        workflowMapper.updateStatus(id, "DRAFT", existing.getVersion());
        log.info("下线工作流：id={}, version={}", id, existing.getVersion());

        Workflow updated = workflowMapper.findById(id);
        return toResponseWithGraph(updated);
    }

    /**
     * 克隆工作流，复制配置 + 节点 + 边，新 owner_id 为当前用户，状态为 DRAFT。
     *
     * @param id 源工作流 ID
     * @param request 克隆请求
     * @return 克隆后的工作流详情
     * @throws BusinessException 当源工作流不存在时抛出 {@link ErrorCode#WORKFLOW_NOT_FOUND}
     */
    @Transactional
    public WorkflowResponse clone(Long id, CloneWorkflowRequest request) {
        Workflow source = findByIdOrThrow(id);

        Workflow cloned = new Workflow();
        cloned.setName(request.getNewName());
        cloned.setDescription(source.getDescription());
        cloned.setStatus("DRAFT");
        cloned.setVersion(1);
        cloned.setIsPublic(false);
        cloned.setOwnerId(permissionChecker.getCurrentUserId());

        workflowMapper.insert(cloned);
        log.info("克隆工作流：sourceId={}, newId={}, newName={}, owner={}",
                id, cloned.getId(), cloned.getName(), cloned.getOwnerId());

        // 复制节点和边
        List<WorkflowNode> sourceNodes = workflowNodeMapper.findByWorkflowId(id);
        if (!sourceNodes.isEmpty()) {
            List<WorkflowNodeRequest> nodeRequests = sourceNodes.stream()
                    .map(this::toNodeRequest)
                    .toList();
            saveNodes(cloned.getId(), nodeRequests);
        }

        List<WorkflowEdge> sourceEdges = workflowEdgeMapper.findByWorkflowId(id);
        if (!sourceEdges.isEmpty()) {
            List<WorkflowEdgeRequest> edgeRequests = sourceEdges.stream()
                    .map(this::toEdgeRequest)
                    .toList();
            saveEdges(cloned.getId(), edgeRequests);
        }

        return toResponseWithGraph(cloned);
    }

    /**
     * 切换工作流的公开/私有可见性（事务）。
     *
     * <p>与 {@link #update(Long, UpdateWorkflowRequest)} 不同，本方法不校验工作流状态，
     * 允许在 DRAFT / PUBLISHED / ARCHIVED 任意状态下切换可见性。
     * 原因：可见性是资源的访问控制元数据，不属于内容变更，不应受状态机约束。
     *
     * <p>权限要求：
     * <ul>
     *   <li>需要 {@code workflow:update} 权限（Controller 层 @PreAuthorize 校验）</li>
     *   <li>资源所有权在 Service 层校验：只有 owner 或 ADMIN 可切换</li>
     * </ul>
     *
     * @param id       工作流 ID
     * @param isPublic true=公开（所有用户可见），false=私有（仅 owner 和 ADMIN 可见）
     * @return 更新后的工作流详情（含节点和边）
     * @throws BusinessException 当资源不存在时抛出 {@link ErrorCode#WORKFLOW_NOT_FOUND}
     * @throws org.springframework.security.access.AccessDeniedException 当非 owner 且非 ADMIN 时抛出
     */
    @Transactional
    public WorkflowResponse updateVisibility(Long id, boolean isPublic) {
        Workflow existing = findByIdOrThrow(id);
        permissionChecker.checkOwnership(existing.getOwnerId());

        // 仅更新 is_public 字段，复用动态 SQL（其他字段为 null 不更新）
        Workflow update = new Workflow();
        update.setId(id);
        update.setIsPublic(isPublic);
        workflowMapper.update(update);
        log.info("更新工作流可见性：id={}, isPublic={}", id, isPublic);

        Workflow updated = workflowMapper.findById(id);
        return toResponseWithGraph(updated);
    }

    // ============ 私有方法 ============

    /**
     * 规范化节点类型：兼容大小写差异，非法/空值回退 AGENT，
     * 避免落库触发 chk_workflow_node_type 约束失败导致整个保存事务回滚。
     */
    private String normalizeNodeType(String nodeType) {
        if (nodeType == null || nodeType.isBlank()) {
            return "AGENT";
        }
        String normalized = nodeType.trim().toUpperCase();
        return switch (normalized) {
            case "START", "END", "AGENT", "TOOL", "CONDITION" -> normalized;
            default -> "AGENT";
        };
    }

    private Workflow findByIdOrThrow(Long id) {
        Workflow workflow = workflowMapper.findById(id);
        if (workflow == null) {
            throw new BusinessException(ErrorCode.WORKFLOW_NOT_FOUND);
        }
        return workflow;
    }

    /**
     * 保存节点列表（批量插入）。
     */
    private void saveNodes(Long workflowId, List<WorkflowNodeRequest> nodeRequests) {
        List<WorkflowNode> nodes = nodeRequests.stream()
                .map(req -> {
                    WorkflowNode node = new WorkflowNode();
                    node.setWorkflowId(workflowId);
                    node.setNodeKey(req.getNodeKey());
                    node.setNodeType(normalizeNodeType(req.getNodeType()));
                    node.setName(req.getName());
                    node.setAgentId(req.getAgentId());
                    node.setAgentOverride(req.getAgentOverride());
                    node.setInputStrategy(req.getInputStrategy() != null ? req.getInputStrategy() : "ALL");
                    node.setInputTemplate(req.getInputTemplate());
                    node.setCondition(req.getCondition());
                    node.setPositionX(req.getPositionX() != null ? req.getPositionX() : 0);
                    node.setPositionY(req.getPositionY() != null ? req.getPositionY() : 0);
                    return node;
                })
                .toList();
        workflowNodeMapper.batchInsert(workflowId, nodes);
    }

    /**
     * 保存边列表（批量插入）。
     */
    private void saveEdges(Long workflowId, List<WorkflowEdgeRequest> edgeRequests) {
        List<WorkflowEdge> edges = edgeRequests.stream()
                .map(req -> {
                    WorkflowEdge edge = new WorkflowEdge();
                    edge.setWorkflowId(workflowId);
                    edge.setSourceNodeKey(req.getSourceNodeKey());
                    edge.setTargetNodeKey(req.getTargetNodeKey());
                    return edge;
                })
                .toList();
        workflowEdgeMapper.batchInsert(workflowId, edges);
    }

    /**
     * 将节点实体转换为请求 DTO（用于发布前的 DAG 校验）。
     */
    private WorkflowNodeRequest toNodeRequest(WorkflowNode node) {
        WorkflowNodeRequest req = new WorkflowNodeRequest();
        req.setNodeKey(node.getNodeKey());
        req.setNodeType(node.getNodeType());
        req.setName(node.getName());
        req.setAgentId(node.getAgentId());
        req.setAgentOverride(node.getAgentOverride());
        req.setInputStrategy(node.getInputStrategy());
        req.setInputTemplate(node.getInputTemplate());
        req.setCondition(node.getCondition());
        req.setPositionX(node.getPositionX());
        req.setPositionY(node.getPositionY());
        return req;
    }

    /**
     * 将边实体转换为请求 DTO（用于发布前的 DAG 校验）。
     */
    private WorkflowEdgeRequest toEdgeRequest(WorkflowEdge edge) {
        WorkflowEdgeRequest req = new WorkflowEdgeRequest();
        req.setSourceNodeKey(edge.getSourceNodeKey());
        req.setTargetNodeKey(edge.getTargetNodeKey());
        return req;
    }

    /**
     * 将工作流实体转换为响应 DTO（不含节点和边）。
     */
    private WorkflowResponse toResponseWithoutGraph(Workflow workflow) {
        WorkflowResponse response = new WorkflowResponse();
        response.setId(workflow.getId());
        response.setName(workflow.getName());
        response.setDescription(workflow.getDescription());
        response.setStatus(workflow.getStatus());
        response.setVersion(workflow.getVersion());
        response.setOwnerId(workflow.getOwnerId());
        // 创建人显示名称：由 Mapper LEFT JOIN user_account 填充，供前端展示"创建人"
        response.setCreatorName(workflow.getOwnerName());
        response.setIsPublic(workflow.getIsPublic());
        response.setCreatedAt(workflow.getCreatedAt());
        response.setUpdatedAt(workflow.getUpdatedAt());
        response.setNodeCount(workflow.getNodeCount());
        response.setEdgeCount(workflow.getEdgeCount());
        return response;
    }

    /**
     * 将工作流实体转换为响应 DTO（含节点和边）。
     */
    private WorkflowResponse toResponseWithGraph(Workflow workflow) {
        WorkflowResponse response = toResponseWithoutGraph(workflow);

        List<WorkflowNode> nodes = workflowNodeMapper.findByWorkflowId(workflow.getId());
        response.setNodes(nodes.stream()
                .map(this::toNodeResponse)
                .toList());

        List<WorkflowEdge> edges = workflowEdgeMapper.findByWorkflowId(workflow.getId());
        response.setEdges(edges.stream()
                .map(this::toEdgeResponse)
                .toList());

        return response;
    }

    private WorkflowNodeResponse toNodeResponse(WorkflowNode node) {
        WorkflowNodeResponse response = new WorkflowNodeResponse();
        response.setId(node.getId());
        response.setNodeKey(node.getNodeKey());
        response.setNodeType(node.getNodeType());
        response.setName(node.getName());
        response.setAgentId(node.getAgentId());
        response.setAgentOverride(node.getAgentOverride());
        response.setInputStrategy(node.getInputStrategy());
        response.setInputTemplate(node.getInputTemplate());
        response.setCondition(node.getCondition());
        response.setPositionX(node.getPositionX());
        response.setPositionY(node.getPositionY());
        response.setCreatedAt(node.getCreatedAt());
        response.setUpdatedAt(node.getUpdatedAt());
        return response;
    }

    private WorkflowEdgeResponse toEdgeResponse(WorkflowEdge edge) {
        WorkflowEdgeResponse response = new WorkflowEdgeResponse();
        response.setId(edge.getId());
        response.setSourceNodeKey(edge.getSourceNodeKey());
        response.setTargetNodeKey(edge.getTargetNodeKey());
        response.setCreatedAt(edge.getCreatedAt());
        return response;
    }
}
