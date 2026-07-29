package com.agentforge.run.engine;

import com.agentforge.workflow.entity.WorkflowEdge;
import com.agentforge.workflow.entity.WorkflowNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.util.List;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

/**
 * ContextManager 单元测试，覆盖上下文聚合的三种策略及 Redis 存储验证。
 *
 * <p>测试维度：
 * <ul>
 *   <li>ALL 策略：菱形 DAG，验证拼接所有上游输出</li>
 *   <li>LATEST 策略：验证只取拓扑序最后一个上游输出</li>
 *   <li>CUSTOM 策略：验证模板变量替换</li>
 *   <li>无上游节点：验证返回工作流输入</li>
 *   <li>recordNodeOutput：验证 Redis set 调用</li>
 * </ul>
 *
 * <p>使用 Mockito mock {@link StringRedisTemplate} 和 {@link ValueOperations}，
 * 不依赖真实 Redis 实例。
 */
@ExtendWith(MockitoExtension.class)
class ContextManagerTest {

    @Mock
    private StringRedisTemplate redisTemplate;

    @Mock
    private ValueOperations<String, String> valueOperations;

    private ContextManager contextManager;

    @BeforeEach
    void setUp() {
        lenient().when(redisTemplate.opsForValue()).thenReturn(valueOperations);
        contextManager = new ContextManager(redisTemplate, new ObjectMapper());
    }

    @Test
    @DisplayName("ALL 策略：菱形 DAG，buildContext(D) 应拼接 B 和 C 的输出")
    void buildContext_allStrategy_shouldConcatenateAllUpstreamOutputs() {
        // 菱形: A -> B, A -> C, B -> D, C -> D
        List<WorkflowNode> nodes = List.of(
                node("A", "ALL"), node("B", "ALL"),
                node("C", "ALL"), node("D", "ALL")
        );
        List<WorkflowEdge> edges = List.of(
                edge("A", "B"), edge("A", "C"),
                edge("B", "D"), edge("C", "D")
        );
        ParsedDag dag = DagParser.parse(nodes, edges);

        when(valueOperations.get("run:1:output:B")).thenReturn("outB");
        when(valueOperations.get("run:1:output:C")).thenReturn("outC");

        String context = contextManager.buildContext(1L, "D", dag, "workflow-input");

        assertTrue(context.contains("【B输出】"));
        assertTrue(context.contains("outB"));
        assertTrue(context.contains("【C输出】"));
        assertTrue(context.contains("outC"));
    }

    @Test
    @DisplayName("LATEST 策略：应只取拓扑序最后一个上游节点输出")
    void buildContext_latestStrategy_shouldReturnLastUpstreamOutput() {
        // 菱形: A -> B, A -> C, B -> D, C -> D
        // D 的上游按拓扑序为 [B, C]，LATEST 取 C
        List<WorkflowNode> nodes = List.of(
                node("A", "ALL"), node("B", "ALL"),
                node("C", "ALL"), node("D", "LATEST")
        );
        List<WorkflowEdge> edges = List.of(
                edge("A", "B"), edge("A", "C"),
                edge("B", "D"), edge("C", "D")
        );
        ParsedDag dag = DagParser.parse(nodes, edges);

        when(valueOperations.get("run:1:output:C")).thenReturn("outC");

        String context = contextManager.buildContext(1L, "D", dag, "workflow-input");

        assertEquals("outC", context);
    }

    @Test
    @DisplayName("CUSTOM 策略：模板 ${B.output} 然后 ${C.output} 应正确渲染")
    void buildContext_customStrategy_shouldRenderTemplate() {
        // 菱形: A -> B, A -> C, B -> D, C -> D
        List<WorkflowNode> nodes = List.of(
                node("A", "ALL"), node("B", "ALL"),
                node("C", "ALL"), nodeWithTemplate("D", "${B.output} 然后 ${C.output}")
        );
        List<WorkflowEdge> edges = List.of(
                edge("A", "B"), edge("A", "C"),
                edge("B", "D"), edge("C", "D")
        );
        ParsedDag dag = DagParser.parse(nodes, edges);

        when(valueOperations.get("run:1:output:B")).thenReturn("outB");
        when(valueOperations.get("run:1:output:C")).thenReturn("outC");

        String context = contextManager.buildContext(1L, "D", dag, "workflow-input");

        assertEquals("outB 然后 outC", context);
    }

    @Test
    @DisplayName("无上游节点：应返回工作流输入")
    void buildContext_noUpstream_shouldReturnWorkflowInput() {
        List<WorkflowNode> nodes = List.of(node("A", "ALL"));
        List<WorkflowEdge> edges = List.of();
        ParsedDag dag = DagParser.parse(nodes, edges);

        String context = contextManager.buildContext(1L, "A", dag, "workflow-input");

        assertEquals("workflow-input", context);
    }

    @Test
    @DisplayName("recordNodeOutput 应调用 Redis set 设置正确的 key、value 和 TTL")
    void recordNodeOutput_shouldCallRedisSet() {
        contextManager.recordNodeOutput(1L, "A", "output-text");

        verify(valueOperations).set("run:1:output:A", "output-text", 24, TimeUnit.HOURS);
    }

    // ============ 辅助方法 ============

    private WorkflowNode node(String key, String strategy) {
        WorkflowNode node = new WorkflowNode();
        node.setNodeKey(key);
        node.setInputStrategy(strategy);
        node.setPositionX(0);
        node.setPositionY(0);
        return node;
    }

    private WorkflowNode nodeWithTemplate(String key, String template) {
        WorkflowNode node = node(key, "CUSTOM");
        node.setInputTemplate(template);
        return node;
    }

    private WorkflowEdge edge(String source, String target) {
        WorkflowEdge edge = new WorkflowEdge();
        edge.setSourceNodeKey(source);
        edge.setTargetNodeKey(target);
        return edge;
    }
}
