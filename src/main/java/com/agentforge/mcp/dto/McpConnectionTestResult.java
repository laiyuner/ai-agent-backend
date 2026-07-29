package com.agentforge.mcp.dto;

import lombok.AllArgsConstructor;
import lombok.Data;

import java.util.List;

/**
 * MCP 连接测试结果 DTO。
 *
 * <p>用于 POST /api/v1/mcp-servers/{id}/test 接口响应。
 * Phase 2 返回骨架结果（connected=false），Phase 4 实现真实的 MCP 连接测试。
 */
@Data
@AllArgsConstructor
public class McpConnectionTestResult {

    /** 是否连接成功 */
    private Boolean connected;

    /** 可用工具列表（连接成功时返回） */
    private List<String> tools;

    /** 消息（连接成功或失败的原因说明） */
    private String message;

    /**
     * 构造 Phase 2 骨架响应（未实现）。
     *
     * @return 骨架响应，connected=false，tools 为空，message 提示 Phase 4 实现
     */
    public static McpConnectionTestResult notImplemented() {
        return new McpConnectionTestResult(false, List.of(),
                "MCP 连接测试在 Phase 4 实现，当前为骨架响应");
    }
}
