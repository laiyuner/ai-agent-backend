package com.agentforge.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

/**
 * Redis 配置类，定制 {@link StringRedisTemplate} 的序列化策略。
 *
 * <p>统一使用 {@link StringRedisSerializer} 对 key 和 value 进行序列化，
 * 避免默认 JDK 序列化产生的二进制乱码，便于在 redis-cli 中直接查看和调试缓存内容。
 */
@Configuration
public class RedisConfig {

    /**
     * 定义 {@link StringRedisTemplate} Bean，key 和 value 均使用字符串序列化。
     *
     * @param connectionFactory Redis 连接工厂（由 Spring Boot 自动配置）
     * @return 配置好序列化器的 StringRedisTemplate 实例
     */
    @Bean
    public StringRedisTemplate stringRedisTemplate(RedisConnectionFactory connectionFactory) {
        StringRedisTemplate template = new StringRedisTemplate(connectionFactory);
        template.setKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(new StringRedisSerializer());
        return template;
    }
}
