package com.agentforge.run.engine;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.workflow.entity.WorkflowEdge;
import com.agentforge.workflow.entity.WorkflowNode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DagParser 单元测试，覆盖 DAG 解析的拓扑序、分层和校验场景。
 *
 * <p>测试维度：
 * <ul>
 *   <li>单节点 DAG：1 节点 0 边，验证 1 层</li>
 *   <li>线性 DAG：A -> B -> C，验证 3 层和拓扑序</li>
 *   <li>菱形 DAG：A -> B, A -> C, B -> D, C -> D，验证分层并发</li>
 *   <li>有环 DAG：A -> B -> A，应抛 BusinessException</li>
 *   <li>孤立节点：多节点无边，应抛 BusinessException</li>
 * </ul>
 */
class DagParserTest {

    @Test
    @DisplayName("单节点 DAG（1 节点 0 边）应解析为 1 层")
    void parse_singleNode_shouldReturnOneLayer() {
        List<WorkflowNode> nodes = List.of(node("A"));
        List<WorkflowEdge> edges = List.of();

        ParsedDag dag = DagParser.parse(nodes, edges);

        assertEquals(1, dag.getTotalNodeCount());
        assertEquals(1, dag.getLayerCount());
        assertEquals(List.of("A"), dag.getTopoOrder());
        assertEquals(List.of(List.of("A")), dag.getLayers());
    }

    @Test
    @DisplayName("线性 DAG（A -> B -> C）应解析为 3 层 [A], [B], [C]，拓扑序为 [A, B, C]")
    void parse_linearDag_shouldReturnThreeLayers() {
        List<WorkflowNode> nodes = List.of(node("A"), node("B"), node("C"));
        List<WorkflowEdge> edges = List.of(
                edge("A", "B"), edge("B", "C")
        );

        ParsedDag dag = DagParser.parse(nodes, edges);

        assertEquals(3, dag.getTotalNodeCount());
        assertEquals(3, dag.getLayerCount());
        assertEquals(List.of("A", "B", "C"), dag.getTopoOrder());
        assertEquals(List.of(List.of("A"), List.of("B"), List.of("C")), dag.getLayers());
        // 验证邻接表
        assertEquals(List.of("B"), dag.getAdjacency().get("A"));
        assertEquals(List.of("C"), dag.getAdjacency().get("B"));
        assertEquals(List.of(), dag.getAdjacency().get("C"));
        // 验证入度
        assertEquals(0, dag.getInDegree().get("A"));
        assertEquals(1, dag.getInDegree().get("B"));
        assertEquals(1, dag.getInDegree().get("C"));
        // 验证上游
        assertEquals(List.of(), dag.getUpstream("A"));
        assertEquals(List.of("A"), dag.getUpstream("B"));
        assertEquals(List.of("B"), dag.getUpstream("C"));
    }

    @Test
    @DisplayName("菱形 DAG（A -> B, A -> C, B -> D, C -> D）应解析为 3 层 [A], [B,C], [D]")
    void parse_diamondDag_shouldReturnThreeLayersWithParallelMiddle() {
        List<WorkflowNode> nodes = List.of(node("A"), node("B"), node("C"), node("D"));
        List<WorkflowEdge> edges = List.of(
                edge("A", "B"), edge("A", "C"),
                edge("B", "D"), edge("C", "D")
        );

        ParsedDag dag = DagParser.parse(nodes, edges);

        assertEquals(4, dag.getTotalNodeCount());
        assertEquals(3, dag.getLayerCount());
        assertEquals(List.of("A", "B", "C", "D"), dag.getTopoOrder());
        assertEquals(List.of(List.of("A"), List.of("B", "C"), List.of("D")), dag.getLayers());
        // D 有两个上游
        assertEquals(List.of("B", "C"), dag.getUpstream("D"));
        assertEquals(2, dag.getInDegree().get("D"));
    }

    @Test
    @DisplayName("有环 DAG（A -> B -> A）应抛 BusinessException")
    void parse_cyclicDag_shouldThrowBusinessException() {
        List<WorkflowNode> nodes = List.of(node("A"), node("B"));
        List<WorkflowEdge> edges = List.of(
                edge("A", "B"), edge("B", "A")
        );

        BusinessException ex = assertThrows(BusinessException.class,
                () -> DagParser.parse(nodes, edges));
        assertEquals(ErrorCode.WORKFLOW_VALIDATION_FAILED, ex.getErrorCode());
    }

    @Test
    @DisplayName("孤立节点（A, B 两节点 0 边）应抛 BusinessException")
    void parse_orphanNodes_shouldThrowBusinessException() {
        List<WorkflowNode> nodes = List.of(node("A"), node("B"));
        List<WorkflowEdge> edges = List.of();

        BusinessException ex = assertThrows(BusinessException.class,
                () -> DagParser.parse(nodes, edges));
        assertEquals(ErrorCode.WORKFLOW_VALIDATION_FAILED, ex.getErrorCode());
        assertTrue(ex.getMessage().contains("孤立"));
    }

    // ============ 辅助方法 ============

    private WorkflowNode node(String key) {
        WorkflowNode node = new WorkflowNode();
        node.setNodeKey(key);
        node.setInputStrategy("ALL");
        node.setPositionX(0);
        node.setPositionY(0);
        return node;
    }

    private WorkflowEdge edge(String source, String target) {
        WorkflowEdge edge = new WorkflowEdge();
        edge.setSourceNodeKey(source);
        edge.setTargetNodeKey(target);
        return edge;
    }
}
