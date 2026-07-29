package com.agentforge.workflow.service;

import com.agentforge.workflow.dto.WorkflowEdgeRequest;
import com.agentforge.workflow.dto.WorkflowNodeRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * DagValidator 单元测试，覆盖 DAG 校验的各种场景。
 *
 * <p>测试维度：
 * <ul>
 *   <li>正常 DAG：线性链、分支合并、多起点</li>
 *   <li>节点 key 唯一性：重复 key</li>
 *   <li>边引用节点存在性：引用不存在的节点</li>
 *   <li>自环检测：source == target</li>
 *   <li>重复边检测</li>
 *   <li>环检测：简单环、复杂环</li>
 * </ul>
 */
class DagValidatorTest {

    @Test
    @DisplayName("正常线性 DAG（A → B → C）应校验通过")
    void validate_linearDag_shouldPass() {
        List<WorkflowNodeRequest> nodes = List.of(
                node("A"), node("B"), node("C")
        );
        List<WorkflowEdgeRequest> edges = List.of(
                edge("A", "B"), edge("B", "C")
        );

        List<String> errors = DagValidator.validate(nodes, edges);

        assertTrue(errors.isEmpty(), "线性 DAG 应校验通过");
    }

    @Test
    @DisplayName("分支合并 DAG（A → B, A → C, B → D, C → D）应校验通过")
    void validate_branchAndMergeDag_shouldPass() {
        List<WorkflowNodeRequest> nodes = List.of(
                node("A"), node("B"), node("C"), node("D")
        );
        List<WorkflowEdgeRequest> edges = List.of(
                edge("A", "B"), edge("A", "C"),
                edge("B", "D"), edge("C", "D")
        );

        List<String> errors = DagValidator.validate(nodes, edges);

        assertTrue(errors.isEmpty(), "分支合并 DAG 应校验通过");
    }

    @Test
    @DisplayName("多起点 DAG（无入度为 0 的单一根节点）应校验通过")
    void validate_multipleRoots_shouldPass() {
        List<WorkflowNodeRequest> nodes = List.of(
                node("A"), node("B"), node("C")
        );
        List<WorkflowEdgeRequest> edges = List.of(
                edge("A", "C"), edge("B", "C")
        );

        List<String> errors = DagValidator.validate(nodes, edges);

        assertTrue(errors.isEmpty(), "多起点 DAG 应校验通过");
    }

    @Test
    @DisplayName("单节点无边应校验通过")
    void validate_singleNodeNoEdges_shouldPass() {
        List<WorkflowNodeRequest> nodes = List.of(node("A"));
        List<WorkflowEdgeRequest> edges = List.of();

        List<String> errors = DagValidator.validate(nodes, edges);

        assertTrue(errors.isEmpty());
    }

    @Test
    @DisplayName("空节点列表应返回错误")
    void validate_emptyNodes_shouldReturnError() {
        List<String> errors = DagValidator.validate(List.of(), List.of());

        assertFalse(errors.isEmpty());
        assertTrue(errors.get(0).contains("不能为空"));
    }

    @Test
    @DisplayName("重复节点 key 应返回错误")
    void validate_duplicateNodeKey_shouldReturnError() {
        List<WorkflowNodeRequest> nodes = List.of(
                node("A"), node("A"), node("B")
        );
        List<WorkflowEdgeRequest> edges = List.of();

        List<String> errors = DagValidator.validate(nodes, edges);

        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(e -> e.contains("重复") && e.contains("A")));
    }

    @Test
    @DisplayName("边引用不存在的源节点应返回错误")
    void validate_edgeSourceNotExist_shouldReturnError() {
        List<WorkflowNodeRequest> nodes = List.of(node("A"), node("B"));
        List<WorkflowEdgeRequest> edges = List.of(edge("X", "B"));

        List<String> errors = DagValidator.validate(nodes, edges);

        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(e -> e.contains("源节点不存在") && e.contains("X")));
    }

    @Test
    @DisplayName("边引用不存在的目标节点应返回错误")
    void validate_edgeTargetNotExist_shouldReturnError() {
        List<WorkflowNodeRequest> nodes = List.of(node("A"), node("B"));
        List<WorkflowEdgeRequest> edges = List.of(edge("A", "Y"));

        List<String> errors = DagValidator.validate(nodes, edges);

        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(e -> e.contains("目标节点不存在") && e.contains("Y")));
    }

    @Test
    @DisplayName("自环边（A → A）应返回错误")
    void validate_selfLoop_shouldReturnError() {
        List<WorkflowNodeRequest> nodes = List.of(node("A"));
        List<WorkflowEdgeRequest> edges = List.of(edge("A", "A"));

        List<String> errors = DagValidator.validate(nodes, edges);

        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(e -> e.contains("自环")));
    }

    @Test
    @DisplayName("重复边应返回错误")
    void validate_duplicateEdge_shouldReturnError() {
        List<WorkflowNodeRequest> nodes = List.of(node("A"), node("B"));
        List<WorkflowEdgeRequest> edges = List.of(
                edge("A", "B"), edge("A", "B")
        );

        List<String> errors = DagValidator.validate(nodes, edges);

        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(e -> e.contains("重复边")));
    }

    @Test
    @DisplayName("简单环（A → B → A）应返回错误")
    void validate_simpleCycle_shouldReturnError() {
        List<WorkflowNodeRequest> nodes = List.of(node("A"), node("B"));
        List<WorkflowEdgeRequest> edges = List.of(
                edge("A", "B"), edge("B", "A")
        );

        List<String> errors = DagValidator.validate(nodes, edges);

        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(e -> e.contains("环")));
    }

    @Test
    @DisplayName("三节点环（A → B → C → A）应返回错误")
    void validate_threeNodeCycle_shouldReturnError() {
        List<WorkflowNodeRequest> nodes = List.of(node("A"), node("B"), node("C"));
        List<WorkflowEdgeRequest> edges = List.of(
                edge("A", "B"), edge("B", "C"), edge("C", "A")
        );

        List<String> errors = DagValidator.validate(nodes, edges);

        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(e -> e.contains("环")));
    }

    @Test
    @DisplayName("复杂图：部分节点成环，部分不成环")
    void validate_partialCycle_shouldReturnError() {
        // A → B → C → D（线性）
        // E → F → E（环）
        List<WorkflowNodeRequest> nodes = List.of(
                node("A"), node("B"), node("C"), node("D"),
                node("E"), node("F")
        );
        List<WorkflowEdgeRequest> edges = List.of(
                edge("A", "B"), edge("B", "C"), edge("C", "D"),
                edge("E", "F"), edge("F", "E")
        );

        List<String> errors = DagValidator.validate(nodes, edges);

        assertFalse(errors.isEmpty());
        assertTrue(errors.stream().anyMatch(e -> e.contains("环")));
        // 错误信息应指出参与环的节点
        assertTrue(errors.stream().anyMatch(e -> e.contains("E") || e.contains("F")));
    }

    @Test
    @DisplayName("菱形 DAG（A → B, A → C, B → D, C → D）应校验通过")
    void validate_diamondDag_shouldPass() {
        List<WorkflowNodeRequest> nodes = List.of(
                node("A"), node("B"), node("C"), node("D")
        );
        List<WorkflowEdgeRequest> edges = List.of(
                edge("A", "B"), edge("A", "C"),
                edge("B", "D"), edge("C", "D")
        );

        List<String> errors = DagValidator.validate(nodes, edges);

        assertTrue(errors.isEmpty());
    }

    // ============ 辅助方法 ============

    private WorkflowNodeRequest node(String key) {
        WorkflowNodeRequest node = new WorkflowNodeRequest();
        node.setNodeKey(key);
        node.setInputStrategy("ALL");
        node.setPositionX(0);
        node.setPositionY(0);
        return node;
    }

    private WorkflowEdgeRequest edge(String source, String target) {
        WorkflowEdgeRequest edge = new WorkflowEdgeRequest();
        edge.setSourceNodeKey(source);
        edge.setTargetNodeKey(target);
        return edge;
    }
}
