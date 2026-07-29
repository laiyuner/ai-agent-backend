package com.agentforge.workflow.controller;

import com.agentforge.common.ApiResponse;
import com.agentforge.common.PageResult;
import com.agentforge.workflow.dto.CloneWorkflowRequest;
import com.agentforge.workflow.dto.CreateWorkflowRequest;
import com.agentforge.workflow.dto.UpdateWorkflowRequest;
import com.agentforge.workflow.dto.ValidateWorkflowRequest;
import com.agentforge.workflow.dto.ValidationResult;
import com.agentforge.workflow.dto.WorkflowResponse;
import com.agentforge.workflow.service.WorkflowService;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

/**
 * 工作流配置管理 API，对应 /api/v1/workflows 端点。
 *
 * <p>提供工作流的增删改查、DAG 校验、发布和克隆接口。
 *
 * <p>权限要求：
 * <ul>
 *   <li>GET /：需要 {@code workflow:read} 权限（ADMIN/DEVELOPER/VIEWER 均有）</li>
 *   <li>GET /{id}：需要 {@code workflow:read} 权限</li>
 *   <li>POST /：需要 {@code workflow:create} 权限（ADMIN/DEVELOPER 有）</li>
 *   <li>PUT /{id}：需要 {@code workflow:update} 权限（ADMIN/DEVELOPER 有），所有权在 Service 层校验</li>
 *   <li>DELETE /{id}：需要 {@code workflow:delete} 权限（ADMIN/DEVELOPER 有），所有权在 Service 层校验</li>
 *   <li>POST /validate：需要 {@code workflow:validate} 权限（ADMIN/DEVELOPER 有）</li>
 *   <li>POST /{id}/publish：需要 {@code workflow:validate} 权限（ADMIN/DEVELOPER 有）</li>
 *   <li>POST /{id}/clone：需要 {@code workflow:clone} 权限（ADMIN/DEVELOPER 有）</li>
 * </ul>
 */
@RestController
@RequestMapping("/api/v1/workflows")
public class WorkflowController {

    private final WorkflowService workflowService;

    public WorkflowController(WorkflowService workflowService) {
        this.workflowService = workflowService;
    }

    /**
     * 分页查询工作流列表，需要 workflow:read 权限。
     *
     * <p>返回结果按 owner_id 或 is_public 过滤：
     * <ul>
     *   <li>ADMIN：可见全部</li>
     *   <li>DEVELOPER/VIEWER：可见自己的 + 公开的</li>
     * </ul>
     *
     * <p>注意：列表查询不返回 nodes 和 edges（避免 N+1 查询）。
     *
     * @param page 页码（从 1 开始，默认 1）
     * @param size 每页记录数（默认 10）
     * @param keyword 关键词（按 name 模糊匹配，可选）
     * @return 分页结果
     */
    @GetMapping
    @PreAuthorize("@permissionChecker.check('workflow:read')")
    public ApiResponse<PageResult<WorkflowResponse>> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size,
            @RequestParam(required = false) String keyword) {
        return ApiResponse.success(workflowService.list(page, size, keyword));
    }

    /**
     * 根据 ID 查询工作流详情（含节点和边），需要 workflow:read 权限。
     *
     * @param id 工作流 ID
     * @return 工作流详情（含节点和边）
     */
    @GetMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('workflow:read')")
    public ApiResponse<WorkflowResponse> getById(@PathVariable Long id) {
        return ApiResponse.success(workflowService.getById(id));
    }

    /**
     * 创建工作流，需要 workflow:create 权限。
     *
     * <p>创建时自动注入当前用户为 owner_id，状态为 DRAFT，版本为 1。
     *
     * @param request 创建请求
     * @return 创建后的工作流详情（含节点和边）
     */
    @PostMapping
    @PreAuthorize("@permissionChecker.check('workflow:create')")
    public ApiResponse<WorkflowResponse> create(@Valid @RequestBody CreateWorkflowRequest request) {
        return ApiResponse.success(workflowService.create(request));
    }

    /**
     * 更新工作流，需要 workflow:update 权限。
     *
     * <p>只有 DRAFT 状态的工作流可以更新。nodes/edges 为 null 时不更新；非 null 时全量替换。
     *
     * @param id 工作流 ID
     * @param request 更新请求
     * @return 更新后的工作流详情
     */
    @PutMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('workflow:update')")
    public ApiResponse<WorkflowResponse> update(
            @PathVariable Long id,
            @Valid @RequestBody UpdateWorkflowRequest request) {
        return ApiResponse.success(workflowService.update(id, request));
    }

    /**
     * 删除工作流，需要 workflow:delete 权限。
     *
     * <p>级联删除节点和边。
     *
     * @param id 工作流 ID
     * @return 无数据的成功响应
     */
    @DeleteMapping("/{id}")
    @PreAuthorize("@permissionChecker.check('workflow:delete')")
    public ApiResponse<Void> delete(@PathVariable Long id) {
        workflowService.delete(id);
        return ApiResponse.success();
    }

    /**
     * DAG 校验，需要 workflow:validate 权限。
     *
     * <p>校验传入的节点和边是否构成有效的 DAG：
     * <ul>
     *   <li>节点 nodeKey 唯一性</li>
     *   <li>边引用的节点存在性</li>
     *   <li>自环检测</li>
     *   <li>环检测（Kahn 拓扑排序）</li>
     * </ul>
     *
     * @param request 校验请求
     * @return 校验结果
     */
    @PostMapping("/validate")
    @PreAuthorize("@permissionChecker.check('workflow:validate')")
    public ApiResponse<ValidationResult> validate(@Valid @RequestBody ValidateWorkflowRequest request) {
        return ApiResponse.success(workflowService.validate(request));
    }

    /**
     * 发布工作流，需要 workflow:validate 权限。
     *
     * <p>发布前会先执行 DAG 校验，通过后更新状态为 PUBLISHED 并递增版本号。
     *
     * @param id 工作流 ID
     * @return 发布后的工作流详情
     */
    @PostMapping("/{id}/publish")
    @PreAuthorize("@permissionChecker.check('workflow:validate')")
    public ApiResponse<WorkflowResponse> publish(@PathVariable Long id) {
        return ApiResponse.success(workflowService.publish(id));
    }

    /**
     * 下线工作流，需要 workflow:validate 权限。
     *
     * <p>将 PUBLISHED 状态的工作流切换回 DRAFT，允许重新编辑。
     * 不递减版本号（保留发布历史）。
     *
     * @param id 工作流 ID
     * @return 下线后的工作流详情
     */
    @PostMapping("/{id}/unpublish")
    @PreAuthorize("@permissionChecker.check('workflow:validate')")
    public ApiResponse<WorkflowResponse> unpublish(@PathVariable Long id) {
        return ApiResponse.success(workflowService.unpublish(id));
    }

    /**
     * 克隆工作流，需要 workflow:clone 权限。
     *
     * <p>复制源工作流的配置、节点和边，新工作流状态为 DRAFT，owner_id 为当前用户。
     *
     * @param id 源工作流 ID
     * @param request 克隆请求
     * @return 克隆后的工作流详情
     */
    @PostMapping("/{id}/clone")
    @PreAuthorize("@permissionChecker.check('workflow:clone')")
    public ApiResponse<WorkflowResponse> clone(
            @PathVariable Long id,
            @Valid @RequestBody CloneWorkflowRequest request) {
        return ApiResponse.success(workflowService.clone(id, request));
    }

    /**
     * 切换工作流的公开/私有可见性，需要 workflow:update 权限。
     *
     * <p>与 PUT /{id} 不同，本接口不校验工作流状态，允许在 DRAFT / PUBLISHED / ARCHIVED
     * 任意状态下切换可见性。可见性是访问控制元数据，不属于内容变更。
     *
     * <p>权限校验：
     * <ul>
     *   <li>权限码：workflow:update（ADMIN/DEVELOPER 有）</li>
     *   <li>所有权：只有 owner 或 ADMIN 可切换（Service 层校验）</li>
     * </ul>
     *
     * @param id       工作流 ID
     * @param isPublic true=公开（所有用户可见），false=私有（仅 owner 和 ADMIN 可见）
     * @return 更新后的工作流详情
     */
    @PatchMapping("/{id}/visibility")
    @PreAuthorize("@permissionChecker.check('workflow:update')")
    public ApiResponse<WorkflowResponse> updateVisibility(
            @PathVariable Long id,
            @RequestParam boolean isPublic) {
        return ApiResponse.success(workflowService.updateVisibility(id, isPublic));
    }
}
