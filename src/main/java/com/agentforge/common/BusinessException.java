package com.agentforge.common;

import lombok.Getter;

/**
 * 业务异常，携带 {@link ErrorCode} 用于业务规则冲突的错误表达。
 *
 * <p>继承 {@link RuntimeException}，属于非受检异常，由
 * {@link com.agentforge.exception.GlobalExceptionHandler} 统一捕获并转换为
 * {@link ApiResponse} 错误响应。
 *
 * <p>使用场景：用户不存在、用户名重复、密码强度不足、权限不足等可预期的业务错误。
 * 对于不可预期的系统错误（如数据库连接失败），应抛出其他异常类型或由框架兜底处理。
 */
@Getter
public class BusinessException extends RuntimeException {

    /** 业务错误码，对应 {@link ErrorCode} 枚举值 */
    private final ErrorCode errorCode;

    /**
     * 构造业务异常，使用 {@link ErrorCode} 自带的 message。
     *
     * @param errorCode 错误码枚举
     */
    public BusinessException(ErrorCode errorCode) {
        super(errorCode.getMessage());
        this.errorCode = errorCode;
    }

    /**
     * 构造业务异常，使用自定义 message 覆盖 {@link ErrorCode} 的默认 message。
     *
     * @param errorCode 错误码枚举
     * @param customMessage 自定义错误信息
     */
    public BusinessException(ErrorCode errorCode, String customMessage) {
        super(customMessage);
        this.errorCode = errorCode;
    }

    /**
     * 构造业务异常，携带原因异常（cause），用于异常链追踪。
     *
     * @param errorCode 错误码枚举
     * @param cause 原始异常
     */
    public BusinessException(ErrorCode errorCode, Throwable cause) {
        super(errorCode.getMessage(), cause);
        this.errorCode = errorCode;
    }
}
