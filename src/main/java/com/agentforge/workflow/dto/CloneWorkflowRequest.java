package com.agentforge.workflow.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 克隆工作流请求 DTO。
 *
 * <p>用于 POST /api/v1/workflows/{id}/clone 接口。
 * 克隆时会复制源工作流的全部配置、节点和边，
 * 新工作流的 owner_id 为当前用户，名称由 newName 指定，状态为 DRAFT。
 */
@Data
public class CloneWorkflowRequest {

    /** 新工作流名称，必填 */
    @NotBlank(message = "新名称不能为空")
    private String newName;
}
