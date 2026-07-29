package com.agentforge.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 统一 API 响应格式，所有接口返回的 JSON 均使用此结构封装。
 *
 * <p>字段说明：
 * <ul>
 *   <li>code：业务状态码，0 表示成功，非 0 表示具体错误（见 {@link ErrorCode}）</li>
 *   <li>message：人类可读的提示信息</li>
 *   <li>data：业务数据，泛型 T 表示具体类型；为 null 时不序列化</li>
 *   <li>timestamp：响应生成时间</li>
 * </ul>
 *
 * <p>使用 {@link JsonInclude.Include#NON_NULL} 策略，null 字段不参与 JSON 序列化，
 * 减小响应体积。
 *
 * @param <T> 业务数据类型
 */
@Data
@JsonInclude(JsonInclude.Include.NON_NULL)
public class ApiResponse<T> {

    /** 业务状态码，0 表示成功，非 0 对应 {@link ErrorCode} 的码值 */
    private int code;
    /** 提示信息 */
    private String message;
    /** 业务数据 */
    private T data;
    /** 响应生成时间 */
    private LocalDateTime timestamp;

    /**
     * 默认构造器，初始化 timestamp 为当前时间。
     */
    public ApiResponse() {
        this.timestamp = LocalDateTime.now();
    }

    /**
     * 构造成功响应，code=0，message="success"。
     *
     * @param data 业务数据
     * @param <T> 业务数据类型
     * @return 成功响应实例
     */
    public static <T> ApiResponse<T> success(T data) {
        ApiResponse<T> response = new ApiResponse<>();
        response.code = 0;
        response.message = "success";
        response.data = data;
        return response;
    }

    /**
     * 构造无数据的成功响应，code=0，message="success"，data=null。
     *
     * @param <T> 业务数据类型
     * @return 无数据的成功响应实例
     */
    public static <T> ApiResponse<T> success() {
        return success(null);
    }

    /**
     * 构造错误响应，使用自定义 code 和 message。
     *
     * @param code 错误码
     * @param message 错误信息
     * @param <T> 业务数据类型
     * @return 错误响应实例
     */
    public static <T> ApiResponse<T> error(int code, String message) {
        ApiResponse<T> response = new ApiResponse<>();
        response.code = code;
        response.message = message;
        return response;
    }

    /**
     * 构造错误响应，使用 {@link ErrorCode} 携带的 code 和 message。
     *
     * @param errorCode 错误码枚举
     * @param <T> 业务数据类型
     * @return 错误响应实例
     */
    public static <T> ApiResponse<T> error(ErrorCode errorCode) {
        return error(errorCode.getCode(), errorCode.getMessage());
    }

    /**
     * 构造错误响应，使用 {@link ErrorCode} 的 code 和自定义 message。
     *
     * @param errorCode 错误码枚举（取其 code 值）
     * @param customMessage 自定义错误信息
     * @param <T> 业务数据类型
     * @return 错误响应实例
     */
    public static <T> ApiResponse<T> error(ErrorCode errorCode, String customMessage) {
        return error(errorCode.getCode(), customMessage);
    }
}
