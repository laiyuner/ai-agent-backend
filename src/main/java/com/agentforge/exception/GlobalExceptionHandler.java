package com.agentforge.exception;

import com.agentforge.common.ApiResponse;
import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.util.stream.Collectors;

/**
 * 全局异常处理器，统一异常响应格式。
 *
 * <p>使用 {@link RestControllerAdvice} 拦截所有 Controller 抛出的异常，转换为
 * {@link ApiResponse} 错误响应，保证接口错误返回结构一致。
 *
 * <p>处理顺序（按异常类型）：
 * <ul>
 *   <li>{@link BusinessException}：业务异常，根据 {@link ErrorCode} 映射 HTTP 状态码</li>
 *   <li>{@link AuthenticationException}：认证失败，返回 401</li>
 *   <li>{@link AccessDeniedException}：权限不足，返回 403</li>
 *   <li>{@link MethodArgumentNotValidException}：参数校验失败，返回 400 并聚合字段错误</li>
 *   <li>{@link Exception}：兜底处理未知异常，返回 500</li>
 * </ul>
 *
 * <p>HTTP 状态码映射规则见 {@link #mapToHttpStatus(ErrorCode)}，
 * 基于 {@link ErrorCode} 的码段（1xxx/2xxx/3xxx/4xxx/5xxx）分类映射。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    /** 日志记录器 */
    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * 处理业务异常，根据错误码映射对应的 HTTP 状态码。
     *
     * @param ex 业务异常
     * @param request HTTP 请求（用于日志记录路径）
     * @return 携带错误码和错误信息的响应
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusinessException(BusinessException ex, HttpServletRequest request) {
        log.warn("Business exception: {} path={}", ex.getMessage(), request.getRequestURI());
        HttpStatus status = mapToHttpStatus(ex.getErrorCode());
        return ResponseEntity.status(status).body(ApiResponse.error(ex.getErrorCode(), ex.getMessage()));
    }

    /**
     * 处理 Spring Security 认证异常（如 Token 无效、未登录），返回 401。
     *
     * @param ex 认证异常
     * @param request HTTP 请求
     * @return 401 响应，携带 TOKEN_INVALID 错误码
     */
    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<ApiResponse<Void>> handleAuthenticationException(AuthenticationException ex, HttpServletRequest request) {
        log.warn("Authentication failed: {} path={}", ex.getMessage(), request.getRequestURI());
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiResponse.error(ErrorCode.TOKEN_INVALID, ex.getMessage()));
    }

    /**
     * 处理权限不足异常，返回 403。
     *
     * @param ex 权限不足异常
     * @param request HTTP 请求
     * @return 403 响应，携带 ACCESS_DENIED 错误码
     */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ApiResponse<Void>> handleAccessDeniedException(AccessDeniedException ex, HttpServletRequest request) {
        log.warn("Access denied: {} path={}", ex.getMessage(), request.getRequestURI());
        return ResponseEntity.status(HttpStatus.FORBIDDEN)
                .body(ApiResponse.error(ErrorCode.ACCESS_DENIED));
    }

    /**
     * 处理 @Valid 参数校验失败异常，聚合所有字段错误信息后返回 400。
     *
     * @param ex 参数校验异常
     * @param request HTTP 请求
     * @return 400 响应，携带 PARAM_INVALID 错误码和聚合后的字段错误信息
     */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Void>> handleValidationException(MethodArgumentNotValidException ex, HttpServletRequest request) {
        String message = ex.getBindingResult().getFieldErrors().stream()
                .map(fe -> fe.getField() + ": " + fe.getDefaultMessage())
                .collect(Collectors.joining("; "));
        log.warn("Validation failed: {} path={}", message, request.getRequestURI());
        return ResponseEntity.status(HttpStatus.BAD_REQUEST)
                .body(ApiResponse.error(ErrorCode.PARAM_INVALID, message));
    }

    /**
     * 兜底处理所有未捕获的异常，返回 500，避免堆栈信息泄露到客户端。
     *
     * @param ex 未知异常
     * @param request HTTP 请求
     * @return 500 响应，携带 INTERNAL_ERROR 错误码
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleGenericException(Exception ex, HttpServletRequest request) {
        log.error("Unexpected error: path={}", request.getRequestURI(), ex);
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(ApiResponse.error(ErrorCode.INTERNAL_ERROR));
    }

    /**
     * 将业务错误码映射为 HTTP 状态码。
     *
     * <p>映射规则：
     * <ul>
     *   <li>登录凭证类错误（INVALID_CREDENTIALS / USER_DISABLED / USER_LOCKED）：
     *       接口本身是 permitAll，凭证验证失败属于请求内容问题，映射 400</li>
     *   <li>Token 失效类（TOKEN_EXPIRED / TOKEN_INVALID / TOKEN_REVOKED / UNAUTHORIZED）：
     *       表示"需要认证但凭证缺失/失效"，映射 401</li>
     *   <li>PASSWORD_RESET_REQUIRED：需要重置密码才能继续，映射 403</li>
     *   <li>ACCESS_DENIED：权限不足，映射 403</li>
     *   <li>2xxx（参数）：400</li>
     *   <li>3xxx（资源不存在）：404</li>
     *   <li>4xxx（业务冲突）：400</li>
     *   <li>{@link ErrorCode#RATE_LIMIT_EXCEEDED}：429</li>
     *   <li>其他：500</li>
     * </ul>
     *
     * <p>设计理由：登录接口是公开的 permitAll 接口，用户名/密码错误不是"未认证"
     * （401 的 RFC 语义），而是"凭证验证失败"。将登录失败与 token 失效区分到不同
     * HTTP 状态码，前端拦截器可安全地用 401 统一触发"跳转登录页"，不会被登录页的
     * 401 误触发。
     *
     * @param errorCode 业务错误码
     * @return 对应的 HTTP 状态码
     */
    private HttpStatus mapToHttpStatus(ErrorCode errorCode) {
        switch (errorCode) {
            // 登录凭证类错误：permitAll 接口的凭证验证失败，属于请求内容问题
            case INVALID_CREDENTIALS, USER_DISABLED, USER_LOCKED:
                return HttpStatus.BAD_REQUEST;
            // Token 失效类：需要认证但凭证缺失/失效
            case TOKEN_EXPIRED, TOKEN_INVALID, TOKEN_REVOKED, UNAUTHORIZED:
                return HttpStatus.UNAUTHORIZED;
            // 权限不足 / 需要重置密码
            case ACCESS_DENIED, PASSWORD_RESET_REQUIRED:
                return HttpStatus.FORBIDDEN;
            default:
                break;
        }
        if (errorCode.getCode() >= 2000 && errorCode.getCode() < 3000) {
            return HttpStatus.BAD_REQUEST;
        }
        if (errorCode.getCode() >= 3000 && errorCode.getCode() < 4000) {
            return HttpStatus.NOT_FOUND;
        }
        if (errorCode.getCode() >= 4000 && errorCode.getCode() < 5000) {
            return HttpStatus.BAD_REQUEST;
        }
        // 5xxx 运行时错误码
        if (errorCode == ErrorCode.RUN_NOT_FOUND) {
            return HttpStatus.NOT_FOUND;
        }
        if (errorCode == ErrorCode.RUN_TERMINATE_FORBIDDEN) {
            return HttpStatus.FORBIDDEN;
        }
        if (errorCode == ErrorCode.RATE_LIMIT_EXCEEDED) {
            return HttpStatus.TOO_MANY_REQUESTS;
        }
        // RUN_ALREADY_FINISHED, WORKFLOW_NOT_PUBLISHED 等业务规则错误 -> 400
        if (errorCode.getCode() >= 5100 && errorCode.getCode() < 5105) {
            return HttpStatus.BAD_REQUEST;
        }
        return HttpStatus.INTERNAL_SERVER_ERROR;
    }
}
