package com.agentforge.config;

import com.agentforge.security.RateLimitFilter;
import lombok.Data;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

/**
 * 接口限流配置。
 *
 * <p>对应 application.yml 中 agentforge.rate-limit.* 配置项：
 * <pre>
 * agentforge:
 *   rate-limit:
 *     enabled: true
 *     default-capacity: 60        # 普通接口每分钟令牌数
 *     default-refill-seconds: 60  # 普通接口填充周期（秒）
 *     login-capacity: 5           # 登录接口每分钟令牌数（更严格）
 *     login-refill-seconds: 60
 * </pre>
 *
 * <p>设计权衡：
 * <ul>
 *   <li>使用本地 Bucket（非 Redis 分布式限流）——MVP 单机部署足够，
 *       多实例部署时改为 Bucket4j + Hazelcast/Redis 即可。</li>
 *   <li>登录接口单独配置更小容量，防止暴力破解。</li>
 *   <li>enabled=false 时不创建 RateLimitFilter Bean，限流完全不生效。</li>
 *   <li>通过 FilterRegistrationBean 注册而非 @Component，避免 Spring
 *       因多构造器无法决定注入哪个的问题；同时精确控制 Filter 注册行为。</li>
 * </ul>
 */
@Data
@Configuration
@ConfigurationProperties(prefix = "agentforge.rate-limit")
public class RateLimitConfig {

    /** 是否启用限流（生产环境建议始终开启） */
    private boolean enabled = true;

    /** 普通接口桶容量（每周期可发出的令牌数） */
    private int defaultCapacity = 60;

    /** 普通接口令牌填充周期（秒） */
    private int defaultRefillSeconds = 60;

    /** 登录接口桶容量（更严格，防暴力破解） */
    private int loginCapacity = 5;

    /** 登录接口令牌填充周期（秒） */
    private int loginRefillSeconds = 60;

    /**
     * 注册 RateLimitFilter 作为 Servlet 容器全局 Filter。
     *
     * <p>使用 @ConditionalOnProperty 控制：enabled=false（或缺省为 false 的非默认场景）时不创建。
     * matchIfMissing=true 表示配置项缺失时默认启用，与 enabled 默认值 true 一致。
     *
     * <p>为什么不用 @Component 直接标注 RateLimitFilter：
     * <ul>
     *   <li>RateLimitFilter 有两个构造器（Spring 注入用 + 测试用），Spring 无法自动决定使用哪个。</li>
     *   <li>通过 @Bean 方法显式构造，注入语义清晰，测试构造器与 Spring 注入解耦。</li>
     * </ul>
     */
    @Bean
    @ConditionalOnProperty(prefix = "agentforge.rate-limit", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    public RateLimitFilter rateLimitFilter() {
        return new RateLimitFilter(defaultCapacity, defaultRefillSeconds,
                loginCapacity, loginRefillSeconds);
    }

    /**
     * 注册 FilterRegistrationBean 控制 RateLimitFilter 的注册行为。
     *
     * <p>关键点：
     * <ul>
     *   <li>setOrder(Ordered.HIGHEST_PRECEDENCE + 1)：在大多数 Filter 之前执行，
     *       但在 TraceIdFilter（HIGHEST_PRECEDENCE）之后，确保限流日志能带上 traceId。</li>
     *   <li>setEnabled(true)：启用全局注册（与 JwtAuthFilter 不同，限流需要覆盖所有请求）。</li>
     *   <li>addUrlPatterns("/*")：明确匹配所有路径。</li>
     * </ul>
     *
     * <p>注意：当 rateLimitFilter() Bean 不存在时（enabled=false），此方法不会创建
     * FilterRegistrationBean（因为 @ConditionalOnBean 限制）。
     */
    @Bean
    @ConditionalOnProperty(prefix = "agentforge.rate-limit", name = "enabled",
            havingValue = "true", matchIfMissing = true)
    public FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(RateLimitFilter filter) {
        FilterRegistrationBean<RateLimitFilter> registration = new FilterRegistrationBean<>(filter);
        registration.setOrder(Ordered.HIGHEST_PRECEDENCE + 1);
        registration.setEnabled(true);
        registration.addUrlPatterns("/*");
        return registration;
    }
}
