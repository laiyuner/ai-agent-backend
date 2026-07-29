# BUG 记录

> 记录开发过程中遇到的问题、原因与解决方式。每条按「功能 / 问题描述 / 原因 / 解决方式」记录。

---

## BUG-001：IDEA 中执行 Maven package 未生成 gRPC 代码

- **日期**：2026-07-29
- **功能**：IDEA 运行/构建相关（非业务功能）

### 问题描述

将项目导入 IntelliJ IDEA 后，在 Maven 插件中执行 `package` 命令，未生成 gRPC 对应的 Java 代码（`AgentRuntimeGrpc.java` 等）。但在命令行依次执行 `mvn clean compile` 和 `mvn spring-boot:run` 可正常运行。

### 原因

gRPC 代码生成依赖一条 extension 链：

1. `pom.xml` 中 `<build><extensions>` 声明了 `os-maven-plugin`，用于探测系统并产出 `${os.detected.classifier}`（本机为 `windows-x86_64`）。
2. `protobuf-maven-plugin` 的 `protocArtifact` 和 `pluginArtifact` 使用 `${os.detected.classifier}`，据此下载对应平台的 `protoc` 与 `protoc-gen-grpc-java` 可执行文件；`compile`/`compile-custom` 默认绑定在 `generate-sources` 阶段。

根本差异**不在生命周期**——`package` 与 `compile` 都包含 `generate-sources` 阶段，都会触发 protobuf 插件。差异在 IDEA 对该 extension 的处理：

- **第一层（根本原因）**：IDEA 的 Maven 导入（import）阶段不执行 `<extensions>` 中声明的 `os-maven-plugin`，导致 `${os.detected.classifier}` 在 IDEA 项目模型中未解析，`protobuf-maven-plugin` 无法解析 `protocArtifact`，`target/generated-sources/protobuf/java` 也未被注册为 source root。于是 Project 视图看不到 `com.agentforge.grpc` 包、编辑器中 gRPC 类飘红，表现为“未生成”（实际磁盘上可能已生成）。命令行是真正的 Maven 进程，会正常激活 extension，故能生成。
- **第二层（放大错觉）**：`package` 会进入 `test` 阶段，测试使用了 Testcontainers（需 Docker）；若 IDEA 环境中 Docker 未就绪，`package` 会在测试阶段失败（此时 proto 早在 `generate-sources` 阶段已生成）。红叉 + Project 看不到 grpc 包，易被误判为“package 未生成 grpc 文件”。命令行用 `compile` 不跑测试，故一路成功。

### 解决方式

当前**未修改任何代码/配置**。命令行 `mvn clean compile` + `mvn spring-boot:run` 可正常运行（磁盘 `target/generated-sources/protobuf/java/com/agentforge/grpc/` 下已生成 21 个文件，含 `AgentRuntimeGrpc.java`）。

若需在 IDEA 内也正常显示/构建，可采用以下任一方式：

1. 将 `os-maven-plugin` 注册到 `~/.m2/settings.xml`，使 IDEA 导入时也能激活、解析 `${os.detected.classifier}`；
2. 在 IDEA 中手动将 `target/generated-sources/protobuf/java` 标记为 Sources Root（右键 → Mark Directory As → Sources Root）；
3. 勾选 Settings → Build, Execution, Deployment → Build Tools → Maven → Runner → Delegate IDE build/run actions to Maven。

**排查方法**：

- 查看 IDEA Maven 执行 `package` 的输出，确认 `protobuf-maven-plugin:0.6.1:compile` 与 `:compile-custom` 两行是否执行 / 报错；
- 查看磁盘 `target/generated-sources/protobuf/java/com/agentforge/grpc/` 是否存在 `AgentRuntimeGrpc.java`；
- 若 proto 两行成功但 `test` 阶段失败，则为 Docker/Testcontainers 问题，非生成问题。

### 相关文件

- `pom.xml`：`<extensions>` 声明 os-maven-plugin（L199-205）、protobuf-maven-plugin 配置（L228-255，`${os.detected.classifier}` 用在 L234、L237）
- `src/main/proto/agent_runtime.proto`：定义 `service AgentRuntime`（server-side streaming），由 `compile-custom` 生成 `AgentRuntimeGrpc.java`

---

## BUG-002：实时流期间节点输入框固定显示 {}，节点完成才显示正确内容

- **日期**：2026-07-29
- **功能**：工作流执行实时展示（WebSocket `NODE_STARTED` 事件）
- **状态**：已修复

### 问题描述

实时流传输期间，前端节点输入框固定显示 `{}`，直到节点完成（`NODE_FINISHED`）才瞬间显示正确的输入内容。

### 原因

`WorkflowExecutorService.buildEventCallback().onStatusChanged` 在节点进入 RUNNING、发布 `NODE_STARTED` 事件时，payload 只放了 `nodeRunId`，**没有 `input` 字段**；而 `NODE_FINISHED` / `NODE_FAILED` 的 payload 含 `input = nodeResult.getInputContext()`。所以流式期间前端拿不到 input，维持初始 `{}`，直到 `NODE_FINISHED` 才拿到。

进一步：`onStatusChanged(String nodeKey, String status)` 回调签名里没有输入上下文--input 由 `Scheduler.executeNodeWithRetry` 通过 `ContextManager.buildContext` 算出后 `request.setInputContext(...)` 写到 `NodeExecutionRequest`，回调接口未暴露它，所以不是漏写一行 `put` 能解决。

### 解决方式

1. `NodeEventCallback` 新增带 `inputContext` 的 default 重载 `onStatusChanged(nodeKey, status, inputContext)`，默认委托旧 2-arg 方法（`NoOpNodeEventCallback` 和现有测试桩无需改动）。
2. `MockNodeRunner` / `GrpcNodeRunner` 在发 RUNNING 时改用 3-arg 重载，传入 `request.getInputContext()`（Scheduler 已在调用前写入）。
3. `WorkflowExecutorService` 回调实现 3-arg 重载，`NODE_STARTED` payload 补 `input`，值与 `NODE_FINISHED` 的 `input` 同源（都来自 `ContextManager.buildContext`），保证流式期间与结束时显示一致。

验证：`mvn test-compile` 通过；`MockNodeRunnerTest` / `SchedulerTest` / `GrpcNodeRunnerTest` 共 14 个单元测试通过，无回归。

### 相关文件

- `NodeEventCallback.java`：新增 3-arg default 重载
- `MockNodeRunner.java`：`execute` 取出 `inputContext` 透传 `doExecute`，`doExecute` 改用 3-arg 回调
- `GrpcNodeRunner.java`：`execute` 发 RUNNING 时传 `request.getInputContext()`
- `WorkflowExecutorService.java`：`buildEventCallback` 的 `onStatusChanged` 补 `input` 到 `NODE_STARTED` payload

---

## BUG-003：查看历史执行详情时节点输入框最外层多一圈 {}

- **日期**：2026-07-29
- **功能**：工作流执行-历史详情输入展示（`GET /api/v1/runs/{runId}`）
- **状态**：未修复（已诊断，方向已定，暂不动）

### 问题描述

从历史记录跳转到执行详情时，节点输入框有值，但最外层多了一圈 `{}`（与实时流期间显示的裸文本不一致）。

### 原因

节点输入上下文是**纯文本字符串**（`ContextManager.buildContext` 返回 `workflowInput` 或上游输出拼接文本，非 JSON）。两条路径对同一份数据表示不一致：

- **实时事件路径**（`NODE_FINISHED`）：`payload.put("input", nodeResult.getInputContext())` 放的是**裸字符串**。
- **持久化/历史路径**：`buildInputContextMap` 把裸字符串包成 `{"input": <字符串>}` 写入 JSONB，历史接口经 `JsonObjectMapTypeHandler` 读回、`RunQueryService.toNodeRunResponse` 原样返回该 **Map**。

前端对历史 `inputContext` 做 `JSON.stringify`，渲染出 `{"input":...}` 这层包装，相对实时裸字符串就"多了一圈 {}"。**后端并无双重包装/转义**--历史接口返回的就是单层 `{"input":...}`，与 bug.md 所述"正确返回结构"一致；bug.md 的三个假设（Map 嵌套 / String 二次转义 / JSONB 二次转换）经代码验证均不成立。

### 解决方式

未修复。经确认暂只修问题 1（BUG-002）。若后续修复，方向已定为**「实时事件也包成 `{"input":...}` 对象」**，与 DB/DTO 的 `Map<String,Object>` 结构统一（需同步前端对事件 `input` 的取值方式）。

### 相关文件

- `WorkflowExecutorService.java`：`buildInputContextMap`（持久化包装）、`NODE_FINISHED` payload（裸字符串 `input`）
- `RunQueryService.java`：`toNodeRunResponse`（历史原样返回 Map）
- `ContextManager.java`：`buildContext`（返回纯文本字符串）
- `JsonObjectMapTypeHandler.java`：JSONB 单次序列化/反序列化（无二次转换）
