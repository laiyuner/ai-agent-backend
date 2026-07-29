package com.agentforge.workflow.service;

import com.agentforge.workflow.dto.WorkflowEdgeRequest;
import com.agentforge.workflow.dto.WorkflowNodeRequest;

import java.util.*;
import java.util.stream.Collectors;

/**
 * DAG（有向无环图）校验器，使用 Kahn 拓扑排序算法检测环。
 *
 * <p>校验维度：
 * <ul>
 *   <li>节点 nodeKey 唯一性：同一工作流内节点 key 不能重复</li>
 *   <li>边引用的节点存在性：source/target 必须在节点列表中存在</li>
 *   <li>自环检测：source != target（数据库 CHECK 约束已保证，这里二次校验）</li>
 *   <li>环检测：使用 Kahn 算法，若拓扑排序后剩余入度 >0 的节点，则存在环</li>
 * </ul>
 *
 * <p>算法复杂度：O(V + E)，V 为节点数，E 为边数。
 */
public final class DagValidator {

    /** 私有构造器，禁止实例化工具类 */
    private DagValidator() {}

    /**
     * 校验节点和边是否构成有效的 DAG。
     *
     * @param nodes 节点列表
     * @param edges 边列表
     * @return 校验通过返回空列表；失败返回错误信息列表
     */
    public static List<String> validate(List<WorkflowNodeRequest> nodes, List<WorkflowEdgeRequest> edges) {
        List<String> errors = new ArrayList<>();

        if (nodes == null || nodes.isEmpty()) {
            errors.add("节点列表不能为空");
            return errors;
        }

        // 1. 校验节点 nodeKey 唯一性
        Set<String> nodeKeys = new HashSet<>();
        Set<String> duplicateKeys = new HashSet<>();
        for (WorkflowNodeRequest node : nodes) {
            if (node.getNodeKey() == null || node.getNodeKey().isBlank()) {
                errors.add("节点 key 不能为空");
                continue;
            }
            if (!nodeKeys.add(node.getNodeKey())) {
                duplicateKeys.add(node.getNodeKey());
            }
        }
        for (String key : duplicateKeys) {
            errors.add("节点 key 重复：" + key);
        }

        if (edges == null || edges.isEmpty()) {
            // 单节点或多节点无边，允许（无环）
            return errors;
        }

        // 2. 校验边引用的节点存在性 + 自环检测
        for (int i = 0; i < edges.size(); i++) {
            WorkflowEdgeRequest edge = edges.get(i);
            if (edge.getSourceNodeKey() == null || edge.getSourceNodeKey().isBlank()) {
                errors.add("第 " + (i + 1) + " 条边的 source 不能为空");
                continue;
            }
            if (edge.getTargetNodeKey() == null || edge.getTargetNodeKey().isBlank()) {
                errors.add("第 " + (i + 1) + " 条边的 target 不能为空");
                continue;
            }
            if (!nodeKeys.contains(edge.getSourceNodeKey())) {
                errors.add("边引用的源节点不存在：" + edge.getSourceNodeKey());
            }
            if (!nodeKeys.contains(edge.getTargetNodeKey())) {
                errors.add("边引用的目标节点不存在：" + edge.getTargetNodeKey());
            }
            if (edge.getSourceNodeKey().equals(edge.getTargetNodeKey())) {
                errors.add("禁止自环：source 和 target 不能相同（" + edge.getSourceNodeKey() + "）");
            }
        }

        // 3. 校验重复边
        Set<String> edgeKeys = new HashSet<>();
        for (WorkflowEdgeRequest edge : edges) {
            String edgeKey = edge.getSourceNodeKey() + "->" + edge.getTargetNodeKey();
            if (!edgeKeys.add(edgeKey)) {
                errors.add("重复边：" + edgeKey);
            }
        }

        // 如果前面校验已失败，不再执行环检测（避免误报）
        if (!errors.isEmpty()) {
            return errors;
        }

        // 4. 环检测：Kahn 拓扑排序算法
        List<String> cycleErrors = detectCycle(nodes, edges);
        errors.addAll(cycleErrors);

        return errors;
    }

    /**
     * 使用 Kahn 算法检测环。
     *
     * <p>算法步骤：
     * <ol>
     *   <li>计算每个节点的入度</li>
     *   <li>将入度为 0 的节点加入队列</li>
     *   <li>出队一个节点，将其所有下游节点的入度减 1，若入度变为 0 则入队</li>
     *   <li>重复步骤 3 直到队列为空</li>
     *   <li>若已处理的节点数 < 总节点数，则存在环</li>
     * </ol>
     *
     * @param nodes 节点列表
     * @param edges 边列表
     * @return 存在环时返回错误信息列表；无环返回空列表
     */
    private static List<String> detectCycle(List<WorkflowNodeRequest> nodes, List<WorkflowEdgeRequest> edges) {
        // 构建邻接表和入度表
        Map<String, List<String>> adjacency = new HashMap<>();
        Map<String, Integer> inDegree = new HashMap<>();

        for (WorkflowNodeRequest node : nodes) {
            adjacency.put(node.getNodeKey(), new ArrayList<>());
            inDegree.put(node.getNodeKey(), 0);
        }

        for (WorkflowEdgeRequest edge : edges) {
            adjacency.get(edge.getSourceNodeKey()).add(edge.getTargetNodeKey());
            inDegree.merge(edge.getTargetNodeKey(), 1, Integer::sum);
        }

        // Kahn 算法
        Queue<String> queue = new LinkedList<>();
        for (Map.Entry<String, Integer> entry : inDegree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.offer(entry.getKey());
            }
        }

        int processedCount = 0;
        while (!queue.isEmpty()) {
            String current = queue.poll();
            processedCount++;
            for (String neighbor : adjacency.get(current)) {
                int newInDegree = inDegree.get(neighbor) - 1;
                inDegree.put(neighbor, newInDegree);
                if (newInDegree == 0) {
                    queue.offer(neighbor);
                }
            }
        }

        List<String> errors = new ArrayList<>();
        if (processedCount < nodes.size()) {
            // 存在环，找出参与环的节点（入度仍 > 0 的节点）
            List<String> cycleNodes = inDegree.entrySet().stream()
                    .filter(e -> e.getValue() > 0)
                    .map(Map.Entry::getKey)
                    .sorted()
                    .collect(Collectors.toList());
            errors.add("工作流存在环，参与环的节点：" + String.join(", ", cycleNodes));
        }
        return errors;
    }
}
