package com.agentforge.exception;

import com.agentforge.common.ApiResponse;
import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;

import static org.junit.jupiter.api.Assertions.*;

/**
 * GlobalExceptionHandler 单元测试
 * 验证异常处理器返回正确的 HTTP 状态码、响应体格式与安全要求
 */
class GlobalExceptionHandlerTest {

    private GlobalExceptionHandler handler;
    private HttpServletRequest request;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();
        request = new MockHttpServletRequest("GET", "/api/v1/test");
    }

    @Test
    void handleBusinessException_withInvalidCredentials_shouldReturn401() {
        BusinessException ex = new BusinessException(ErrorCode.INVALID_CREDENTIALS);

        ResponseEntity<ApiResponse<Void>> response = handler.handleBusinessException(ex, request);

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertEquals(ErrorCode.INVALID_CREDENTIALS.getCode(), response.getBody().getCode());
        assertEquals(ErrorCode.INVALID_CREDENTIALS.getMessage(), response.getBody().getMessage());
    }

    @Test
    void handleBusinessException_withAccessDenied_shouldReturn403() {
        // ACCESS_DENIED 的 code 是 1008，落在 1xxx 段但应映射为 403 而非 401
        BusinessException ex = new BusinessException(ErrorCode.ACCESS_DENIED);

        ResponseEntity<ApiResponse<Void>> response = handler.handleBusinessException(ex, request);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertEquals(ErrorCode.ACCESS_DENIED.getCode(), response.getBody().getCode());
    }

    @Test
    void handleBusinessException_withUserNotFound_shouldReturn404() {
        BusinessException ex = new BusinessException(ErrorCode.USER_NOT_FOUND);

        ResponseEntity<ApiResponse<Void>> response = handler.handleBusinessException(ex, request);

        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertEquals(ErrorCode.USER_NOT_FOUND.getCode(), response.getBody().getCode());
    }

    @Test
    void handleBusinessException_withUsernameExists_shouldReturn400() {
        BusinessException ex = new BusinessException(ErrorCode.USERNAME_EXISTS);

        ResponseEntity<ApiResponse<Void>> response = handler.handleBusinessException(ex, request);

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals(ErrorCode.USERNAME_EXISTS.getCode(), response.getBody().getCode());
    }

    @Test
    void handleBusinessException_withRateLimitExceeded_shouldReturn429() {
        BusinessException ex = new BusinessException(ErrorCode.RATE_LIMIT_EXCEEDED);

        ResponseEntity<ApiResponse<Void>> response = handler.handleBusinessException(ex, request);

        assertEquals(HttpStatus.TOO_MANY_REQUESTS, response.getStatusCode());
        assertEquals(ErrorCode.RATE_LIMIT_EXCEEDED.getCode(), response.getBody().getCode());
    }

    @Test
    void handleBusinessException_withInternalError_shouldReturn500() {
        BusinessException ex = new BusinessException(ErrorCode.INTERNAL_ERROR);

        ResponseEntity<ApiResponse<Void>> response = handler.handleBusinessException(ex, request);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(ErrorCode.INTERNAL_ERROR.getCode(), response.getBody().getCode());
    }

    @Test
    void handleAuthenticationException_shouldReturn401WithTokenInvalidCode() {
        AuthenticationException ex = new AuthenticationException("bad token") {};

        ResponseEntity<ApiResponse<Void>> response = handler.handleAuthenticationException(ex, request);

        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertEquals(ErrorCode.TOKEN_INVALID.getCode(), response.getBody().getCode());
    }

    @Test
    void handleAccessDeniedException_shouldReturn403WithAccessDeniedCode() {
        AccessDeniedException ex = new AccessDeniedException("no permission");

        ResponseEntity<ApiResponse<Void>> response = handler.handleAccessDeniedException(ex, request);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode());
        assertEquals(ErrorCode.ACCESS_DENIED.getCode(), response.getBody().getCode());
    }

    @Test
    void handleGenericException_shouldReturn500AndNotLeakMessage() {
        // 安全要求：handleGenericException 不得返回 ex.getMessage()，避免泄露内部错误细节
        String sensitiveMessage = "NullPointerException at com.agentforge.internal.SecretService:42";
        Exception ex = new RuntimeException(sensitiveMessage);

        ResponseEntity<ApiResponse<Void>> response = handler.handleGenericException(ex, request);

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals(ErrorCode.INTERNAL_ERROR.getCode(), response.getBody().getCode());
        assertEquals(ErrorCode.INTERNAL_ERROR.getMessage(), response.getBody().getMessage());
        // 关键断言：响应消息不得包含原始异常的敏感信息
        assertNotEquals(sensitiveMessage, response.getBody().getMessage());
        assertFalse(response.getBody().getMessage().contains("SecretService"));
    }
}
