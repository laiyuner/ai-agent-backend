package com.agentforge.common;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ApiResponseTest {

    @Test
    void success_shouldReturnCodeZeroAndData() {
        ApiResponse<String> response = ApiResponse.success("hello");

        assertEquals(0, response.getCode());
        assertEquals("success", response.getMessage());
        assertEquals("hello", response.getData());
        assertNotNull(response.getTimestamp());
    }

    @Test
    void error_shouldReturnNonZeroCodeAndMessage() {
        ApiResponse<Void> response = ApiResponse.error(1001, "用户名或密码错误");

        assertEquals(1001, response.getCode());
        assertEquals("用户名或密码错误", response.getMessage());
        assertNull(response.getData());
    }

    @Test
    void errorWithErrorCode_shouldUseErrorCodeFields() {
        ApiResponse<Void> response = ApiResponse.error(ErrorCode.INVALID_CREDENTIALS);

        assertEquals(ErrorCode.INVALID_CREDENTIALS.getCode(), response.getCode());
        assertEquals(ErrorCode.INVALID_CREDENTIALS.getMessage(), response.getMessage());
    }
}
