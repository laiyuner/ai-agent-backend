package com.agentforge.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;

/**
 * 链路追踪 Filter，为每个 HTTP 请求生成或复用 traceId，并写入 MDC 供日志输出使用。
 *
 * <p>处理流程：
 * <ol>
 *   <li>从请求头 {@code X-Trace-Id} 读取客户端传入的 traceId</li>
 *   <li>校验 traceId 格式（8-64 位字母数字或连字符），不合法则生成新的 UUID（去横线）</li>
 *   <li>将 traceId 写入 {@link MDC}（key 为 traceId），供 logback 日志模式引用</li>
 *   <li>将 traceId 回写到响应头 {@code X-Trace-Id}，便于客户端关联</li>
 *   <li>请求结束后清理 MDC，避免线程池复用导致的 traceId 串扰</li>
 * </ol>
 *
 * <p>使用 {@link Ordered#HIGHEST_PRECEDENCE} 优先级，确保在其他 Filter 之前执行，
 * 使所有日志都能携带 traceId。
 *
 * <p>安全说明：对客户端传入的 traceId 做格式校验，防止日志污染和 CRLF 注入。
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class TraceIdFilter extends OncePerRequestFilter {

    /** traceId 在 HTTP 头中的字段名 */
    private static final String TRACE_ID_HEADER = "X-Trace-Id";
    /** traceId 在 MDC 中的 key */
    private static final String TRACE_ID_MDC_KEY = "traceId";
    /** 客户端传入 traceId 的合法格式：8-64 位字母数字或连字符 */
    private static final java.util.regex.Pattern TRACE_ID_PATTERN =
            java.util.regex.Pattern.compile("^[a-zA-Z0-9\\-]{8,64}$");

    /**
     * 处理每个请求：解析/生成 traceId，写入 MDC，回写响应头，并在 finally 中清理 MDC。
     *
     * @param request HTTP 请求
     * @param response HTTP 响应
     * @param filterChain 过滤器链
     * @throws ServletException Servlet 异常
     * @throws IOException IO 异常
     */
    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                     FilterChain filterChain) throws ServletException, IOException {
        String traceId = request.getHeader(TRACE_ID_HEADER);
        // 校验客户端传入的 traceId：非空 + 长度/字符集合法，防止日志污染和 CRLF 注入
        if (traceId == null || traceId.isBlank() || !TRACE_ID_PATTERN.matcher(traceId).matches()) {
            traceId = UUID.randomUUID().toString().replace("-", "");
        }
        MDC.put(TRACE_ID_MDC_KEY, traceId);
        response.setHeader(TRACE_ID_HEADER, traceId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            MDC.clear();
        }
    }
}
