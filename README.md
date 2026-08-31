# AgentForge Backend

AgentForge 多智能体协同调度系统的后端，基于 Spring Boot 3.2 + Java 17 构建。

负责用户/权限管理（RBAC）、工作流编排、DAG 调度、gRPC 调用 Python Agent Runtime、WebSocket 实时推流、LLM 供应商与 MCP 服务器配置管理。

## 仓库结构（单仓库）

```
ai-agent-backend/
├── src/                    # Java 后端（本 README 主要描述对象）
├── python/                 # Python gRPC Agent Runtime（LangChain + MCP）
│   └── agentforge_runtime/
├── web/                    # Vue 3 + TS 前端
├── .env.example            # 环境变量模板
├── pom.xml
├── BUG记录.md              # 历史问题排查记录
├── 部署指南.md
└── 核心功能实现解析.md
```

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
| Agent Runtime | Python + LangChain + MCP | 见 `python/requirements.txt` |

## 环境要求

- **JDK 17+**
- **Maven 3.8+**
- **PostgreSQL 14+**
- **Redis 6+**
- （可选）RabbitMQ 3.10+（当前预留，未实际使用）
- （可选）Python 3.10+（仅 `AGENTFORGE_NODE_RUNNER_TYPE=grpc` 时需要，见下文"与 Python Runtime 的集成"）
- （可选）Node.js 18+（前端 `web/`，独立构建运行）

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
# 在仓库根目录执行（Java 工程就在根目录，不是 backend/ 子目录）

# 编译（跳过测试快速构建）
mvn clean package -DskipTests

# 启动（dev profile，使用 application-dev.yml）
java -jar target/agentforge-backend-1.0.0-SNAPSHOT.jar

# 或用 Maven 直接运行
mvn spring-boot:run
```

默认监听 `http://localhost:8080`，context-path 为 `/`。

首次启动时 Flyway 会自动执行 `src/main/resources/db/migration/` 下的 SQL 创建表结构和内置数据（当前至 V1.6.0）。

### 4. 启动前端（可选）

```bash
cd web
npm install
npm run dev     # 默认 http://localhost:3000
```

### 5. 启动 Python Runtime（真实执行 Agent 时需要）

```bash
cd python
pip install -r requirements.txt
python -m agentforge_runtime.server    # 监听 0.0.0.0:50051
```

详见下文"与 Python Runtime 的集成"。

### 6. 切换 Profile

| Profile | 用途 | 配置文件 |
|---------|------|----------|
| `dev`（默认） | 本地开发，提供默认 JWT/AES 密钥 | `application-dev.yml` |
| `test` | 集成测试，使用 Testcontainers | `application-test.yml` |

切换方式：`-Dspring.profiles.active=test` 或修改 `application.yml` 中 `spring.profiles.active`。

### 7. 切换节点执行器

- `AGENTFORGE_NODE_RUNNER_TYPE=mock`：MockNodeRunner，返回固定文本，不调用 LLM（默认，便于独立调试）
- `AGENTFORGE_NODE_RUNNER_TYPE=grpc`：GrpcNodeRunner，通过 gRPC 调用 Python Runtime 执行真实 Agent（LangChain ReAct / OpenAI Functions 双模式 + MCP 工具）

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

## 目录结构（Java 后端）

```
src/
├── main/
│   ├── java/com/agentforge/
│   │   ├── AgentForgeApplication.java       # 启动入口
│   │   ├── common/                          # 通用工具（ApiResponse/ErrorCode/CryptoUtil/TypeHandler）
│   │   ├── config/                          # Spring 配置（Security/Redis/RateLimit/TraceId）
│   │   ├── exception/                       # 全局异常处理
│   │   ├── security/                        # JWT 认证、权限校验、限流
│   │   ├── user/                            # 用户/角色/权限/认证（含首次登录强制改密）
│   │   ├── agent/                           # Agent 配置（system_prompt/LLM/MCP 绑定）
│   │   ├── workflow/                        # 工作流 CRUD + DAG 校验
│   │   ├── llm/                             # LLM 供应商配置（API Key 加密存储）
│   │   ├── mcp/                             # MCP 服务器配置
│   │   ├── run/                             # 工作流执行编排
│   │   │   ├── controller/                  # REST 接口
│   │   │   ├── service/                     # WorkflowExecutorService（核心编排）+ RunQueryService（历史查询）
│   │   │   ├── engine/                      # DAG 解析、分层调度、重试、上下文管理
│   │   │   ├── grpc/                        # gRPC 客户端（调用 Python Runtime）
│   │   │   ├── entity/                      # WorkflowRun / NodeRun 实体
│   │   │   └── mapper/                      # MyBatis Mapper
│   │   ├── ws/                              # WebSocket 实时推流
│   │   │   ├── config/                      # WebSocket 配置
│   │   │   ├── auth/                        # 握手期 JWT 校验
│   │   │   ├── handler/                     # 消息处理（subscribe/heartbeat/replay）
│   │   │   ├── redis/                       # 事件发布、Redis Pub/Sub 监听、事件序列号
│   │   │   └── dto/                         # WebSocketEvent 等数据传输对象
│   │   ├── dashboard/                       # 仪表盘统计
│   │   └── health/                          # 健康检查
│   ├── proto/
│   │   └── agent_runtime.proto              # gRPC 协议定义（与 Python 共享）
│   └── resources/
│       ├── application.yml                  # 主配置
│       ├── application-dev.yml              # dev profile
│       ├── application-test.yml             # test profile
│       ├── db/migration/                    # Flyway 迁移脚本（V1.0.0 ~ V1.6.0）
│       ├── mapper/                          # MyBatis XML Mapper
│       └── logback-spring.xml               # 日志配置
└── test/
    ├── java/com/agentforge/                 # 单元测试 + 端到端测试（Phase1~3d）
    └── resources/application-e2e.yml        # E2E 测试配置
```

## 核心模块说明

### 执行编排（run/）

`WorkflowExecutorService` 是核心编排服务：

1. `startRun(workflowId, input, userId)`：校验工作流状态（须 PUBLISHED）、构建快照、创建 WorkflowRun、异步启动执行
2. `executeRun(runId)`：加载快照 -> DAG 解析 -> 预创建 NodeRun（PENDING）-> 调用 Scheduler 分层并发执行 -> 持久化结果
3. 通过 `NodeEventCallback` 实时发布 WebSocket 事件（NODE_STARTED/OUTPUT_CHUNK/TOOL_CALLED/LOG/NODE_FINISHED 等）
4. 执行时从 `llm_provider_config` 解密 API Key，随 gRPC 请求下发给 Python Runtime（数据库未配置时 Python 侧回退到其 `.env` 环境变量）

### DAG 调度（run/engine/）

- `DagParser`：解析节点和边为分层 DAG（Kahn 拓扑分层）
- `Scheduler`：分层并发执行，同层节点并发、层间串行；支持节点级重试（指数退避）、条件跳过、超时控制
- `ContextManager`：构建节点输入上下文（上游节点输出存 Redis，按策略聚合：ALL 全拼接 / LATEST 取最后 / CUSTOM 模板渲染）
- `RetryPolicy`：判断可重试性（超时/网络错误可重试，参数错误不可重试）

### gRPC 调用（run/grpc/）

- `GrpcNodeRunner`：实现 `NodeRunner` 接口，通过 gRPC server-side streaming 调用 Python Runtime
- 支持 chunk / tool_call / final / error 四种事件类型
- 超时控制通过 `stub.withDeadlineAfter` 实现
- 可重试错误标记 `[RETRYABLE]` 便于 Scheduler 识别

### WebSocket 实时推流（ws/）

- `WorkflowWebSocketHandler`：处理客户端消息（subscribe/unsubscribe/heartbeat/replay）
- `WebSocketEventPublisher`：发布事件到 Redis Pub/Sub + 缓存到 Redis List（断线重连按序号补发）
- `RedisMessageListener`：订阅 Redis Pub/Sub，广播到订阅该 runId 的所有 WebSocket 会话
- 事件类型：RUN_STARTED / NODE_STARTED / OUTPUT_CHUNK / TOOL_CALLED / LOG / NODE_FINISHED / NODE_RETRYING / NODE_FAILED / RUN_FINISHED

### 认证与权限（security/ + user/）

- JWT 双 Token 机制：Access Token（2h）+ Refresh Token（7d，HttpOnly Cookie）
- 首次登录强制改密：用户状态 `PASSWORD_RESET` 时登录响应和 `/auth/me` 均返回 `mustResetPassword=true`，改密走 `PUT /api/v1/auth/me`
- RBAC 权限模型：User -> Role -> Permission（30 个权限码），前端以 `/auth/me` 返回的 `permissions` 权限码为唯一权限事实来源
- 内置三角色权限边界（V1.6.0 收紧后）：ADMIN 全部；DEVELOPER 工作流/Agent 增删改查执行（自己的+公开的）、MCP 仅自己的；VIEWER 全局只读
- `PermissionChecker`：基于 Spring Security `@PreAuthorize` 的方法级权限校验
- `RateLimitFilter`：基于 Bucket4j 的接口限流（登录接口 5 次/分钟，业务接口 60 次/分钟）

### 资源所有权与审计

- Agent / Workflow 响应包含 `ownerName` / `creatorName`（JOIN 用户表取 `COALESCE(display_name, username)`），避免前端显示裸 ownerId
- node_run 记录在执行开始时预创建（PENDING），`started_at` 在节点真实开跑时写入；查询按 `started_at ASC NULLS LAST` 排序，即节点列表顺序 = 真实执行顺序

## API 概览

| 模块 | 前缀 | 说明 |
|------|------|------|
| 认证 | `/api/v1/auth` | 登录、登出、刷新 token、当前用户信息（含 permissions/mustResetPassword）、修改密码 |
| 用户 | `/api/v1/users` | 用户 CRUD、分配角色 |
| 角色 | `/api/v1/roles` | 角色 CRUD、权限分配（含 userCount 统计） |
| Agent | `/api/v1/agents` | Agent 配置、绑定 MCP（mcpServers 全量替换）、克隆 |
| 工作流 | `/api/v1/workflows` | 工作流 CRUD、DAG 校验、上线/下线、克隆 |
| 执行 | `/api/v1/workflows/{id}/runs` | 触发执行、查询执行历史 |
| 执行记录 | `/api/v1/runs` | 执行列表、详情（含 nodeRuns）、终止 |
| LLM | `/api/v1/llm-providers` | LLM 供应商配置、连接测试（Key AES-256-GCM 加密落库） |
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
| V1.4.0 | 工作流节点类型与节点级参数覆写（agent_override） |
| V1.5.0 | 重置种子 Agent 与工作流 |
| V1.5.1 | 重置种子 MCP 服务器（含文件系统服务器，默认停用） |
| V1.5.2 | Agent-MCP 绑定关系初始化 |
| V1.6.0 | 收紧角色权限边界（DEVELOPER/VIEWER 收回用户读权限，VIEWER 收回执行权限） |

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

### Python 侧（易错点）

- **延迟导入必须放在使用它的函数内**：`mcp_session_pool.py` 曾因函数拆分重构把 `MCPLangChainAdapter` 的局部 import 留在旧函数、调用移到新函数导致 `NameError`，所有为规避循环依赖而做的函数内 import，在重构移动代码时必须随调用点一起移动
- **MCP enabled_tools 空列表语义 = 启用全部工具**（与 Java 侧约定一致），不要按"空=禁用全部"解释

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
- 确认 Python Runtime 已启动：`cd python && python -m agentforge_runtime.server`
- 调大 `agentforge.grpc.deadline-ms`（默认 60000ms）
- 检查 Agent 的 `timeoutMs` 配置

### 3. WebSocket 推流乱码

**现象**：节点输出面板显示乱码（"閽濓綔"等），但数据库存储正常

**原因**：`RedisMessageListener.onMessage` 中 `new String(message.getBody())` 未指定编码，Windows 上用 GBK 解码 UTF-8 字节

**解决**：已修复为 `new String(message.getBody(), StandardCharsets.UTF_8)`，详见 [BUG记录.md](BUG记录.md)

### 4. LLM API Key 解密失败

**现象**：调用 LLM 时报 `IllegalBlockSizeException` 或 `BadPaddingException`

**原因**：`AES_KEY` 环境变量与加密时不一致

**解决**：确保 `AES_KEY` 在所有环境使用同一值，更换密钥需重新加密所有 API Key

### 5. LLM 返回 429（限流/过载）

**现象**：节点失败，错误含 `Error code: 429`。智谱错误码 `1302` = 账户速率限制（请求频率超窗），`1305` = 模型访问量过大（服务端过载）

**原因**：免费档模型（如 glm-4-flash）限流紧，而 DAG 同层并发 × ReAct 多轮迭代 × 双层重试（LangChain `max_retries` + 引擎节点重试）会成倍放大瞬时请求量

**解决**：
- 对 429 类错误将节点重试次数覆写为 0（重试纯加压，等窗口恢复更有效）
- 减小同层并发节点数或收窄 ReAct `max_iterations`
- 错峰运行或换限流宽松的模型

### 6. 绑定 MCP 的节点报 MCPToolArgs 参数校验错误

**现象**：`MCPToolArgs ... Field required [type=missing, input_value={'path': ...}]` 或 ReAct `Missing 'Action:'` 解析错误

**原因**：小参数量模型在 ReAct 文本协议下手写多参数工具调用 JSON 不可靠（漏字段/参数错位）。**不是**工具名或参数传递问题

**解决**：将该 Agent 的类型从 `react` 切换为 `openai_functions`（原生 function calling 结构化通道，`agent_executor.py` 已实现双模式）

### 7. 历史审计页日志比实时模式少

**现象**：实时监控日志丰富，从执行历史跳转后只有工具调用和终态日志

**原因**：设计使然——实时模式消费 WebSocket 事件流；历史模式由 node_run 状态快照反推日志摘要（重试原因、OUTPUT_CHUNK 分片不落库）

## 与 Python Runtime 的集成

1. 安装依赖并启动：`cd python && pip install -r requirements.txt && python -m agentforge_runtime.server`（监听 `0.0.0.0:50051`）
2. 设置 `AGENTFORGE_NODE_RUNNER_TYPE=grpc`
3. gRPC 连接配置见 `application.yml` 中 `agentforge.grpc`：
   - `host`：Python Runtime 地址（默认 `127.0.0.1`）
   - `port`：Python Runtime 端口（默认 `50051`）
   - `deadline-ms`：gRPC 调用超时（默认 `60000`ms）

gRPC 协议定义见 `src/main/proto/agent_runtime.proto`，与 Python Runtime 共享（`python/generate_proto.py` 生成桩代码）。

**LLM API Key 唯一来源：数据库**。生产环境 Java 与 Python 部署在不同目录，无法共享 .env，因此架构上约定 API Key 只存 `llm_provider_config` 表（AES-256-GCM 加密），执行时由 Java 引擎解密后随 gRPC 请求下发给 Python Runtime；Python 端（`llm_provider.py`）不做任何环境变量/.env 兜底。grpc 模式下 Key 缺失会在构建节点请求时快速失败（run 标记 FAILED，错误信息含配置指引）；`python/.env` 中的 `ZHIPU_API_KEY` 等变量已废弃，需在【LLM 供应商管理】页面配置。V1.8.0 起供应商目录整体入库：三家具商为迁移种子行（密钥待配置），自定义供应商（千问/混元/Ollama 等）经 PUT upsert 创建，展示元数据（显示名/默认模型/模型列表）存 `display_name/default_model/supported_models` 列；Python 端无供应商白名单，任意 OpenAI 兼容供应商均可执行。V1.9.0 新增 keyless 支持：免密钥本地服务（Ollama 种子行即此形态）允许密钥为空，执行引擎以占位符下发；连接测试通用化为 OpenAI 兼容探测，任意供应商可测。

**Python Runtime 主要模块**：

| 模块 | 职责 |
|------|------|
| `server.py` | gRPC 服务器、优雅关闭 |
| `agent_runtime_servicer.py` | gRPC 服务实现（server-side streaming） |
| `agent_executor.py` | Agent 执行（ReAct / OpenAI Functions 双模式） |
| `llm_provider.py` | LLM 工厂（api_key/base_url/model 三项均由 gRPC 请求携带，本地只校验、缺一即报错） |
| `mcp_session_pool.py` | MCP 会话池（连接复用、TTL 工具列表缓存） |
| `mcp_langchain_adapter.py` | MCP 工具转 LangChain 工具（含 enabled_tools 白名单过滤） |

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

- [BUG 记录](BUG记录.md)
- [部署指南](部署指南.md)
- [核心功能实现解析](核心功能实现解析.md)
- [DAG 可视化画布功能详解](20260829_DAG可视化画布功能详解.md)
- [Python 工程排查修复说明](20260829_Python工程排查修复说明.md)
- [MCP 性能优化修改说明](python/MCP性能优化修改说明.md)
- 前端协作指令（交付 Gemini 执行）：仓库根目录 `前端修改指令*.md` 系列文件
