package com.agentforge.agent.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 克隆 Agent 请求 DTO。
 *
 * <p>用于 POST /api/v1/agents/{id}/clone 接口。
 * 克隆时会复制源 Agent 的全部配置和 MCP 关联，
 * 新 Agent 的 owner_id 为当前用户，名称由 newName 指定。
 */
@Data
public class CloneAgentRequest {

    /** 新 Agent 名称，必填 */
    @NotBlank(message = "新名称不能为空")
    private String newName;
}
