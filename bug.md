问题 1：实时流传输期间输入框固定是 {}，流程结束瞬间才显示正确内容
1. 数据来源与前端流转逻辑
   流传输期间：前端依靠 WebSocket 推送的 NODE_STARTED 事件包中的 payload 提取节点输入。
   流程结束时：前端依靠 WebSocket 推送的 NODE_FINISHED 事件包中的 payload.input 提取节点输入。
2. 原因分析（后端问题）
   现象根因：后端在节点开始执行、发布 NODE_STARTED WebSocket 事件时，payload 中没有附带节点的输入上下文 input 字段（或者该字段值为 null / 字段名不匹配）。
   为什么结束时能瞬间显示：因为后端在节点完成发布 NODE_FINISHED WebSocket 事件时，payload 里放入了 "input": nodeResult.getInputContext()，所以前端收到 NODE_FINISHED 的一瞬间更新了输入。
3. 给后端 GLM5.2 的排查/修复建议
   排查位置：后端 WorkflowExecutorService 或 GrpcNodeRunner 中发布 NODE_STARTED 事件的代码逻辑。
   修复方式：在发布 WebSocketEventType.NODE_STARTED 事件时，将节点输入上下文放入 payload：
   code
   Java
   Map<String, Object> payload = new LinkedHashMap<>();
   payload.put("status", "RUNNING");
   payload.put("input", nodeRequest.getInputContext()); // ← 补充此字段！
   eventPublisher.publishEvent(WebSocketEventType.NODE_STARTED, runId, nodeKey, payload);
   问题 2：查看历史数据跳转过来时，输入框有值但最外层多了 {}（双重包装/转义）
1. 数据来源与前端流转逻辑
   数据来源于历史记录接口：GET /api/v1/runs/{runId}。
   前端调用 api.getRun(runId)，取得 API 返回的 nodeRuns[].inputContext 字段。
   前端执行 JSON.stringify(nr.inputContext, null, 2) 格式化为 JSON 文本展示在输入框中。
2. 原因分析（后端问题）
   出现外层多了一层 {} 或带有双重转义，通常有以下 3 种后端持久化/序列化场景：
   Map 嵌套包装（最常见）：后端在生成或持久化 inputContext 时，把已经包含输入的 Map（例如 {"input": "xxx"}）又作为 value 塞进了另一个 Map 里（比如 {"inputContext": {"input": "xxx"}} 或 {"inputContext": "{...}"}），导致最终的数据结构变成了 {"inputContext": {"input": "xxx"}}。前端 JSON.stringify 格式化后，最外层自然多了一圈 {}。
   二次 JSON 序列化（String 转义）：后端 DB 存的是 JSON 字符串（如 "{ \"input\": \"xxx\" }"），而 NodeRunResponse DTO 中把 inputContext 的类型写成了 String 或未用正确的 Jackson 反序列化为 Map/Object。当 Spring 将 DTO 序列化为 HTTP 响应时，Jackson 对这个 String 又做了一次 JSON 编码，导致 HTTP 返回的数据变成了 "\"{\\\"input\\\": ...}\""（带转义双引号的字符串）。
   ORM / JSONB 类型处理器二次转换：MyBatis / JPA 写入 node_run 表的 input_context (JSONB) 列时，执行了 JSON.stringify；读取时又没有自动转换回 Map，导致拿到的对象本身就是带有层级包裹的字符串。
3. 给后端 GLM5.2 的排查/修复建议
   排查步骤：
   用 curl 或 Postman 直接请求 GET /api/v1/runs/{runId} 接口，查看返回的原始 JSON 报文中 nodeRuns[0].inputContext 的真实结构：
   如果返回的是 {"inputContext": {"input": "xxx"}} 这种嵌套结构，说明后端写入或组装 DTO 时重复包装了一层 key。
   如果返回的是 "\"{\\\"input\\\": ...}\""（外层带双引号和转义斜杠），说明 DTO 字段类型与 Jackson 序列化配置不匹配。
   正确返回结构：nodeRuns[0].inputContext 应该直接是一个纯粹的 JSON 对象或 Map：
   code
   JSON
   {
   "nodeRuns": [
   {
   "nodeKey": "node-1",
   "inputContext": {
   "input": "用户输入的提示词内容"
   }
   }
   ]
   }