# AgentForge Backend

AgentForge 多 Agent 编排平台的 Java 后端，基于 Spring Boot 3.2 + Java 17 构建。

负责用户/权限管理、工作流编排、DAG 调度、gRPC 调用 Python Agent、WebSocket 实时推流。

## 技术栈

| 分类 | 技术 | 版本 |
|------|------|------|
| 框架 | Spring Boot | 3.2.5 |
| 语言 | Java | 17 |
| 持久层 | MyBatis Spring Boot | 3.0.3 |
| 数据库 | PostgreSQL | 42.7.3 driver |
| 缓存/消息 | Redis（StringRedisTemplate + Pub/Sub） | - |
| 消息队列 | RabbitMQ（预留） | - |
| 认证 | Spring Security + JWT (jjwt) | 0.12.5 |
| 限流 | Bucket4j | 8.10.1 |
| gRPC | grpc-java + protobuf | 1.62.2 / 3.25.3 |
| 数据库迁移 | Flyway | - |
| 测试 | JUnit 5 + Testcontainers | 1.19.7 |
| 构建 | Maven | - |

## 环境要求

- **JDK 17+**
- **Maven 3.8+**
- **PostgreSQL 14+**
- **Redis 6+**
- （可选）RabbitMQ 3.10+（当前预留，未实际使用）
- （可选）Python Runtime（仅 `node-runner.type=grpc` 时需要，见 [python-runtime/README.md](../python-runtime/README.md)）

## 快速开始

### 1. 准备基础设施

确保 PostgreSQL 和 Redis 已启动，并能从本机访问。

### 2. 配置环境变量

复制 `.env.example` 为 `.env`，填入实际值：

```bash
cp .env.example .env
```

必填项：

| 变量 | 说明 | 示例 |
|------|------|------|
| `DB_HOST` / `DB_PORT` / `DB_NAME` | PostgreSQL 连接 | `192.168.98.146` / `5432` / `ai_agent` |
| `DB_USER` / `DB_PASSWORD` | 数据库账号 | `postgres` / `your-password` |
| `REDIS_HOST` / `REDIS_PORT` / `REDIS_PASSWORD` | Redis 连接 | `192.168.98.146` / `6379` / `your-password` |
| `JWT_SECRET` | JWT 签名密钥（≥256 bit） | 随机 32+ 字符 |
| `AES_KEY` | LLM API Key 加密密钥（≥32 字符） | 随机 32+ 字符 |

可选项：

| 变量 | 说明 | 默认 |
|------|------|------|
| `AGENTFORGE_NODE_RUNNER_TYPE` | 节点执行器类型 `mock` / `grpc` | `mock` |
| `CORS_ORIGINS` | CORS 允许来源（逗号分隔） | `http://localhost:3000,http://127.0.0.1:3000` |

### 3. 编译与启动

```bash
cd backend

# 编译（跳过测试快速构建）
mvn clean package -DskipTests

# 启动（dev profile，使用 application-dev.yml）
java -jar target/agentforge-backend-1.0.0-SNAPSHOT.jar

# 或用 Maven 直接运行
mvn spring-boot:run
```

默认监听 `http://localhost:8080`，context-path 为 `/`。

首次启动时 Flyway 会自动执行 `src/main/resources/db/migration/` 下的 SQL 创建表结构和内置数据。

### 4. 切换 Profile

| Profile | 用途 | 配置文件 |
|---------|------|----------|
| `dev`（默认） | 本地开发，提供默认 JWT/AES 密钥 | `application-dev.yml` |
| `test` | 集成测试，使用 Testcontainers | `application-test.yml` |

切换方式：`-Dspring.profiles.active=test` 或修改 `application.yml` 中 `spring.profiles.active`。

### 5. 切换节点执行器

- `AGENTFORGE_NODE_RUNNER_TYPE=mock`：MockNodeRunner，返回固定文本，不调用 LLM（默认，便于独立调试）
- `AGENTFORGE_NODE_RUNNER_TYPE=grpc`：GrpcNodeRunner，通过 gRPC 调用 Python Runtime 执行真实 Agent

grpc 模式需要 Python Runtime 已启动（默认 `127.0.0.1:50051`），连接配置见 `application.yml` 中 `agentforge.grpc`。

## 测试

```bash
# 运行所有测试（需 Docker，Testcontainers 会自动启动 PostgreSQL/Redis）
mvn test

# 运行单个测试类
mvn test -Dtest=SchedulerTest

# 运行端到端测试
mvn test -Dtest=Phase3cEndToEndTest
```

测试基类 `TestcontainersBase` 会自动启动 PostgreSQL 和 Redis 容器，无需手动准备。

## 目录结构

```
backend/
├── src/
│   ├── main/
│   │   ├── java/com/agentforge/
│   │   │   ├── AgentForgeApplication.java       # 启动入口
│   │   │   ├── common/                          # 通用工具（ApiResponse/ErrorCode/CryptoUtil/TypeHandler）
│   │   │   ├── config/                          # Spring 配置（Security/Redis/RateLimit/TraceId）
│   │   │   ├── exception/                       # 全局异常处理
│   │   │   ├── security/                        # JWT 认证、权限校验、限流
│   │   │   ├── user/                            # 用户/角色/权限/认证
│   │   │   ├── agent/                           # Agent 配置（system_prompt/LLM/MCP 绑定）
│   │   │   ├── workflow/                        # 工作流 CRUD + DAG 校验
│   │   │   ├── llm/                             # LLM 供应商配置（API Key 加密存储）
│   │   │   ├── mcp/                             # MCP 服务器配置
│   │   │   ├── run/                             # 工作流执行编排
│   │   │   │   ├── controller/                  # REST 接口
│   │   │   │   ├── service/                     # WorkflowExecutorService（核心编排）
│   │   │   │   ├── engine/                      # DAG 解析、分层调度、重试、上下文管理
│   │   │   │   ├── grpc/                        # gRPC 客户端（调用 Python Runtime）
│   │   │   │   ├── entity/                      # WorkflowRun / NodeRun 实体
│   │   │   │   └── mapper/                      # MyBatis Mapper
│   │   │   ├── ws/                              # WebSocket 实时推流
│   │   │   │   ├── config/                      # WebSocket 配置
│   │   │   │   ├── auth/                        # 握手期 JWT 校验
│   │   │   │   ├── handler/                     # 消息处理（subscribe/heartbeat/replay）
│   │   │   │   ├── redis/                       # 事件发布、Redis Pub/Sub 监听、事件序列号
│   │   │   │   └── dto/                         # WebSocketEvent 等数据传输对象
│   │   │   ├── dashboard/                       # 仪表盘统计
│   │   │   └── health/                          # 健康检查
│   │   ├── proto/
│   │   │   └── agent_runtime.proto              # gRPC 协议定义（与 Python 共享）
│   │   └── resources/
│   │       ├── application.yml                  # 主配置
│   │       ├── application-dev.yml              # dev profile
│   │       ├── application-test.yml             # test profile
│   │       ├── db/migration/                    # Flyway 迁移脚本
│   │       ├── mapper/                          # MyBatis XML Mapper
│   │       └── logback-spring.xml               # 日志配置
│   └── test/
│       ├── java/com/agentforge/                 # 单元测试 + 端到端测试
│       └── resources/application-e2e.yml        # E2E 测试配置
├── .env.example                                 # 环境变量模板
├── pom.xml                                      # Maven 构建配置
└── README.md
```

## 核心模块说明

### 执行编排（run/）

`WorkflowExecutorService` 是核心编排服务：

1. `startRun(workflowId, input, userId)`：校验工作流状态、构建快照、创建 WorkflowRun、异步启动执行
2. `executeRun(runId)`：加载快照 -> DAG 解析 -> 创建 NodeRun -> 调用 Scheduler 分层并发执行 -> 持久化结果
3. 通过 `NodeEventCallback` 实时发布 WebSocket 事件（NODE_STARTED/OUTPUT_CHUNK/LOG/NODE_FINISHED 等）

### DAG 调度（run/engine/）

- `DagParser`：解析节点和边为分层 DAG
- `Scheduler`：分层并发执行，同层节点并发、层间串行；支持节点级重试（指数退避）、条件跳过、超时控制
- `ContextManager`：构建节点输入上下文（前驱节点输出 + 工作流输入）
- `RetryPolicy`：判断可重试性（超时/网络错误可重试，参数错误不可重试）

### gRPC 调用（run/grpc/）

- `GrpcNodeRunner`：实现 `NodeRunner` 接口，通过 gRPC server-side streaming 调用 Python Runtime
- 支持 chunk / tool_call / final / error 四种事件类型
- 超时控制通过 `stub.withDeadlineAfter` 实现
- 可重试错误标记 `[RETRYABLE]` 便于 Scheduler 识别

### WebSocket 实时推流（ws/）

- `WorkflowWebSocketHandler`：处理客户端消息（subscribe/unsubscribe/heartbeat/replay）
- `WebSocketEventPublisher`：发布事件到 Redis Pub/Sub + 缓存到 Redis List（断线重连补发）
- `RedisMessageListener`：订阅 Redis Pub/Sub，广播到订阅该 runId 的所有 WebSocket 会话
- 事件类型：RUN_STARTED / NODE_STARTED / OUTPUT_CHUNK / TOOL_CALLED / LOG / NODE_FINISHED / NODE_RETRYING / NODE_FAILED / RUN_FINISHED

### 认证与权限（security/ + user/）

- JWT 双 Token 机制：Access Token（2h）+ Refresh Token（7d，HttpOnly Cookie）
- RBAC 权限模型：User -> Role -> Permission
- `PermissionChecker`：基于 Spring Security `@PreAuthorize` 的方法级权限校验
- `RateLimitFilter`：基于 Bucket4j 的接口限流（登录接口 5 次/分钟，业务接口 60 次/分钟）

## API 概览

| 模块 | 前缀 | 说明 |
|------|------|------|
| 认证 | `/api/v1/auth` | 登录、登出、刷新 token、当前用户信息 |
| 用户 | `/api/v1/users` | 用户 CRUD、分配角色 |
| 角色 | `/api/v1/roles` | 角色 CRUD、权限分配 |
| Agent | `/api/v1/agents` | Agent 配置、绑定 MCP |
| 工作流 | `/api/v1/workflows` | 工作流 CRUD、DAG 校验、上线/下线、克隆 |
| 执行 | `/api/v1/workflows/{id}/runs` | 触发执行、查询执行历史 |
| 执行记录 | `/api/v1/runs` | 执行列表、详情、终止 |
| LLM | `/api/v1/llm-providers` | LLM 供应商配置、连接测试 |
| MCP | `/api/v1/mcp-servers` | MCP 服务器配置、连接测试 |
| 仪表盘 | `/api/v1/dashboard` | 统计数据 |
| WebSocket | `/ws` | 实时推流（握手期携带 JWT） |

详细接口定义见 `src/main/java/com/agentforge/*/controller/*.java` 中的 Javadoc。

## 数据库迁移

Flyway 自动执行 `src/main/resources/db/migration/` 下的 SQL：

| 版本 | 说明 |
|------|------|
| V1.0.0 | 创建 user/role/permission 表 |
| V1.0.1 | 初始化内置角色和权限 |
| V1.0.2 | 修复 user.status CHECK 约束 |
| V1.0.3 | 添加列注释 |
| V1.1.0 | 创建配置表（agent/workflow/llm/mcp） |
| V1.2.0 | 创建运行时表（workflow_run/node_run） |
| V1.3.0 | 初始化内置工作流 |
| V1.3.1 | 初始化内置 MCP 服务器 |

新增迁移脚本命名规范：`V{major}.{minor}.{patch}__{description}.sql`，版本号必须递增。

## 编码规范

### 字符编码（重要）

- **所有 `new String(byte[])` 必须显式指定 `StandardCharsets.UTF_8`**：Windows 中文系统 JVM 默认编码是 GBK，会导致 Redis Pub/Sub 消息解码乱码（历史踩坑点）
- **JVM 启动参数建议添加**：`-Dfile.encoding=UTF-8 -Dsun.jnu.encoding=UTF-8`
- gRPC protobuf 默认 UTF-8，无需额外处理
- Jackson 默认 UTF-8，无需额外处理

### MyBatis TypeHandler

JSONB 字段必须指定 typeHandler，否则会抛 `PSQLException: column is of type jsonb but expression is of type character varying`：

```xml
<insert id="insert">
  INSERT INTO node_run (input_context, ...) VALUES
  (#{inputContext, typeHandler=com.agentforge.common.JsonObjectMapTypeHandler}, ...)
</insert>
```

### 异步调用

`@Async` 方法必须通过 Spring 代理调用（不能 `this.method()`），`WorkflowExecutorService` 使用 `@Lazy` 自注入解决：

```java
private final WorkflowExecutorService self;
// 调用时用 self.executeRun() 而非 this.executeRun()
```

## 常见问题

### 1. Flyway 迁移失败

**现象**：启动时报 `FlywayMigrationException`，提示 checksum mismatch 或 migration failed

**原因**：已执行的迁移脚本被修改，或数据库被污染

**解决**：
```sql
-- 清库重建（开发环境）
DROP DATABASE ai_agent;
CREATE DATABASE ai_agent;
-- 重启后端，Flyway 会重新执行所有迁移
```

### 2. gRPC 调用超时（DEADLINE_EXCEEDED）

**现象**：节点执行失败，错误信息含 `[RETRYABLE] gRPC 调用失败 (DEADLINE_EXCEEDED)`

**原因**：LLM 响应慢或 Python Runtime 未启动

**解决**：
- 确认 Python Runtime 已启动：`python -m agentforge_runtime.server`
- 调大 `agentforge.grpc.deadline-ms`（默认 60000ms）
- 检查 Agent 的 `timeoutMs` 配置

### 3. WebSocket 推流乱码

**现象**：节点输出面板显示乱码（"閽濓綔"等），但数据库存储正常

**原因**：`RedisMessageListener.onMessage` 中 `new String(message.getBody())` 未指定编码，Windows 上用 GBK 解码 UTF-8 字节

**解决**：已修复为 `new String(message.getBody(), StandardCharsets.UTF_8)`，详见 [bug-records.md](../docs/superpowers/bug-records.md) BUG-7.4

### 4. LLM API Key 解密失败

**现象**：调用 LLM 时报 `IllegalBlockSizeException` 或 `BadPaddingException`

**原因**：`AES_KEY` 环境变量与加密时不一致

**解决**：确保 `AES_KEY` 在所有环境使用同一值，更换密钥需重新加密所有 API Key

## 与 Python Runtime 的集成

1. 启动 Python Runtime：`python -m agentforge_runtime.server`（监听 `0.0.0.0:50051`）
2. 设置 `AGENTFORGE_NODE_RUNNER_TYPE=grpc`
3. gRPC 连接配置见 `application.yml` 中 `agentforge.grpc`：
   - `host`：Python Runtime 地址（默认 `127.0.0.1`）
   - `port`：Python Runtime 端口（默认 `50051`）
   - `deadline-ms`：gRPC 调用超时（默认 `60000`ms）

gRPC 协议定义见 `src/main/proto/agent_runtime.proto`，与 Python Runtime 共享。

## 性能调优

### 数据库连接池

`application-dev.yml` 中 HikariCP 配置：
- `maximum-pool-size: 10`：生产环境可调大到 20-30
- `connection-timeout: 30000`：30s 超时

### 调度线程池

`SchedulerConfig` 中 `schedulerExecutor` 线程池：
- 核心线程数：CPU 核数
- 最大线程数：CPU 核数 × 2
- 队列容量：100

### gRPC

- `deadline-ms`：单次调用超时，搜索类 Agent 建议调到 120000ms
- `max-inbound-message-bytes`：16MB，大输出场景可调大

## 监控

- 健康检查：`GET /actuator/health`
- 应用信息：`GET /actuator/info`
- 指标：`GET /actuator/metrics`

## 相关文档

- [Python Runtime README](../python-runtime/README.md)
- [Bug 记录](../docs/superpowers/bug-records.md)
- [设计文档目录](../docs/superpowers/design/)
- [实现计划目录](../docs/superpowers/plans/)
