package com.agentforge.common;

import lombok.Getter;

/**
 * 错误码枚举，统一管理全系统业务错误码。
 *
 * <p>码段划分：
 * <ul>
 *   <li>0：SUCCESS，表示成功</li>
 *   <li>1xxx：认证相关（登录失败、Token 失效、权限不足等）</li>
 *   <li>2xxx：参数相关（参数校验失败、缺少必填参数）</li>
 *   <li>3xxx：资源相关（用户、角色、LLM 配置等资源不存在）</li>
 *   <li>4xxx：业务相关（用户名已存在、密码强度不足等业务规则冲突）</li>
 *   <li>5xxx：系统相关（内部错误、数据库错误、缓存错误、限流、加密、LLM 连接等）</li>
 * </ul>
 *
 * <p>HTTP 状态码映射规则见
 * {@link com.agentforge.exception.GlobalExceptionHandler#mapToHttpStatus(ErrorCode)}。
 */
@Getter
public enum ErrorCode {

    /** 成功 */
    SUCCESS(0, "success"),

    /** 用户名或密码错误 */
    INVALID_CREDENTIALS(1001, "用户名或密码错误"),
    /** 用户已被禁用 */
    USER_DISABLED(1002, "用户已被禁用"),
    /** 用户已被锁定，需等待解锁 */
    USER_LOCKED(1003, "用户已被锁定，请稍后再试"),
    /** Token 已过期 */
    TOKEN_EXPIRED(1004, "Token 已过期"),
    /** Token 无效 */
    TOKEN_INVALID(1005, "Token 无效"),
    /** Token 已被撤销（登出） */
    TOKEN_REVOKED(1006, "Token 已被撤销"),
    /** 未登录 */
    UNAUTHORIZED(1007, "未登录"),
    /** 无权访问该资源 */
    ACCESS_DENIED(1008, "无权访问该资源"),
    /** 需要重置密码才能继续操作 */
    PASSWORD_RESET_REQUIRED(1009, "需要重置密码"),

    /** 参数校验失败 */
    PARAM_INVALID(2001, "参数校验失败"),
    /** 缺少必填参数 */
    PARAM_MISSING(2002, "缺少必填参数"),

    /** 用户不存在 */
    USER_NOT_FOUND(3001, "用户不存在"),
    /** 角色不存在 */
    ROLE_NOT_FOUND(3002, "角色不存在"),
    /** LLM 供应商配置不存在 */
    LLM_PROVIDER_NOT_FOUND(3003, "LLM 供应商配置不存在"),
    /** MCP 服务器不存在 */
    MCP_SERVER_NOT_FOUND(3004, "MCP 服务器不存在"),
    /** Agent 不存在 */
    AGENT_NOT_FOUND(3005, "Agent 不存在"),
    /** 工作流不存在 */
    WORKFLOW_NOT_FOUND(3006, "工作流不存在"),

    /** 用户名已存在 */
    USERNAME_EXISTS(4001, "用户名已存在"),
    /** 密码强度不足，至少 8 位且包含字母和数字 */
    PASSWORD_TOO_WEAK(4002, "密码强度不足，至少 8 位且包含字母和数字"),
    /** 资源被引用，无法删除 */
    RESOURCE_IN_USE(4003, "资源被引用，无法删除"),
    /** 工作流校验失败 */
    WORKFLOW_VALIDATION_FAILED(4004, "工作流校验失败"),
    /** 工作流状态不允许此操作 */
    WORKFLOW_STATUS_NOT_ALLOWED(4005, "工作流状态不允许此操作"),

    /** 系统内部错误 */
    INTERNAL_ERROR(5001, "系统内部错误"),
    /** 数据库错误 */
    DATABASE_ERROR(5002, "数据库错误"),
    /** 缓存（Redis）错误 */
    REDIS_ERROR(5003, "缓存错误"),
    /** 请求过于频繁，触发限流 */
    RATE_LIMIT_EXCEEDED(5004, "请求过于频繁，请稍后再试"),
    /** 加密/解密错误 */
    CRYPTO_ERROR(5005, "加密/解密错误"),
    /** LLM 连接或调用失败 */
    LLM_CONNECTION_ERROR(5006, "LLM 连接或调用失败"),

    /** 执行记录不存在 */
    RUN_NOT_FOUND(5101, "执行记录不存在"),
    /** 执行已结束，无法终止 */
    RUN_ALREADY_FINISHED(5102, "执行已结束，无法终止"),
    /** 无权终止此执行 */
    RUN_TERMINATE_FORBIDDEN(5103, "无权终止此执行"),
    /** 工作流未发布，无法执行 */
    WORKFLOW_NOT_PUBLISHED(5104, "工作流未发布，无法执行"),
    /** 工作流执行失败 */
    RUN_EXECUTE_FAILED(5105, "工作流执行失败");

    /** 错误码数值 */
    private final int code;
    /** 错误信息 */
    private final String message;

    /**
     * 枚举构造器。
     *
     * @param code 错误码数值
     * @param message 错误信息
     */
    ErrorCode(int code, String message) {
        this.code = code;
        this.message = message;
    }
}
