package com.agentforge;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

/**
 * Testcontainers 基类，为集成测试提供隔离的 PostgreSQL + Redis 容器。
 *
 * <p>使用方式：集成测试类继承此基类即可获得容器化的 PostgreSQL 和 Redis。
 *
 * <p>注意：
 * <ul>
 *   <li>需要本机安装 Docker。</li>
 *   <li>容器在所有测试共享的静态字段中启动，整个测试套件只启动一次（性能考虑）。</li>
 *   <li>每个测试类运行后不会清理数据库状态——如需隔离，应在 @BeforeEach 中清理相关表。</li>
 *   <li>Flyway 会自动应用所有迁移脚本，确保测试库 schema 与生产一致。</li>
 * </ul>
 *
 * <p>无 Docker 环境时，集成测试类应通过 @EnabledIfEnvironmentVariable 或 @Disabled 标注跳过。
 */
@Testcontainers
public abstract class TestcontainersBase {

    @Container
    static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
            DockerImageName.parse("postgres:15-alpine"))
            .withDatabaseName("agentforge_test")
            .withUsername("test")
            .withPassword("test");

    @Container
    static GenericContainer<?> redis = new GenericContainer<>(
            DockerImageName.parse("redis:7-alpine"))
            .withExposedPorts(6379);

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.data.redis.host", redis::getHost);
        registry.add("spring.data.redis.port", () -> redis.getMappedPort(6379));
        registry.add("spring.data.redis.password", () -> "");
        registry.add("spring.flyway.locations", () -> "classpath:db/migration");
        // 测试环境禁用限流，避免集成测试被限流拦截
        registry.add("agentforge.rate-limit.enabled", () -> "false");
    }
}
