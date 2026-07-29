package com.agentforge.workflow.dto;

import lombok.Data;

import java.time.OffsetDateTime;

/**
 * 工作流边响应 DTO。
 */
@Data
public class WorkflowEdgeResponse {

    /** 主键 ID */
    private Long id;

    /** 源节点 key */
    private String sourceNodeKey;

    /** 目标节点 key */
    private String targetNodeKey;

    /** 创建时间 */
    private OffsetDateTime createdAt;
}
