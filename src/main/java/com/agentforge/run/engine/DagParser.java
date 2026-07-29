package com.agentforge.run.engine;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.workflow.dto.WorkflowEdgeRequest;
import com.agentforge.workflow.dto.WorkflowNodeRequest;
import com.agentforge.workflow.entity.WorkflowEdge;
import com.agentforge.workflow.entity.WorkflowNode;
import com.agentforge.workflow.service.DagValidator;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;

/**
 * DAG 解析器，将工作流的节点和边解析为 {@link ParsedDag}。
 *
 * <p>解析结果包含拓扑序、分层（用于并发调度）和邻接表，供分层并发调度器使用。
 *
 * <p>解析流程：
 * <ol>
 *   <li>基础校验：调用 {@link DagValidator#validate} 做节点唯一性、边引用、自环、环检测</li>
 *   <li>构建邻接表：遍历边，建立 source -> [target...] 映射</li>
 *   <li>计算入度：遍历边，累加每个 target 节点的入度</li>
 *   <li>孤立节点校验：多节点场景下，既无上游又无下游的节点视为孤立节点</li>
 *   <li>拓扑排序：Kahn 算法，入度为 0 的节点入队，出队后削减下游入度</li>
 *   <li>分层：第 0 层为入度为 0 的节点，移除后入度变 0 的为下一层</li>
 * </ol>
 *
 * <p>算法复杂度：O(V + E)，V 为节点数，E 为边数。
 *
 * <p>无状态工具类，通过静态方法 {@link #parse} 调用。
 */
public final class DagParser {

    /** 私有构造器，禁止实例化工具类 */
    private DagParser() {}

    /**
     * 解析工作流节点和边为 {@link ParsedDag}。
     *
     * @param nodes 工作流节点列表
     * @param edges 工作流边列表
     * @return 解析后的 DAG（含拓扑序和分层）
     * @throws BusinessException 如果 DAG 校验失败（环、孤立节点等），
     *                           错误码为 {@link ErrorCode#WORKFLOW_VALIDATION_FAILED}
     */
    public static ParsedDag parse(List<WorkflowNode> nodes, List<WorkflowEdge> edges) {
        // 1. 基础校验：转换为 DTO 后调用 DagValidator
        List<WorkflowNodeRequest> nodeRequests = toNodeRequests(nodes);
        List<WorkflowEdgeRequest> edgeRequests = toEdgeRequests(edges);
        List<String> errors = DagValidator.validate(nodeRequests, edgeRequests);
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.WORKFLOW_VALIDATION_FAILED,
                    String.join("; ", errors));
        }

        // 2. 构建邻接表 + 节点映射
        Map<String, List<String>> adjacency = new LinkedHashMap<>();
        Map<String, WorkflowNode> nodeMap = new LinkedHashMap<>();
        for (WorkflowNode node : nodes) {
            adjacency.put(node.getNodeKey(), new ArrayList<>());
            nodeMap.put(node.getNodeKey(), node);
        }
        if (edges != null) {
            for (WorkflowEdge edge : edges) {
                adjacency.get(edge.getSourceNodeKey()).add(edge.getTargetNodeKey());
            }
        }

        // 3. 计算入度
        Map<String, Integer> inDegree = new LinkedHashMap<>();
        for (String key : nodeMap.keySet()) {
            inDegree.put(key, 0);
        }
        if (edges != null) {
            for (WorkflowEdge edge : edges) {
                inDegree.merge(edge.getTargetNodeKey(), 1, Integer::sum);
            }
        }

        // 4. 孤立节点校验：多节点场景下，既无上游又无下游的节点为孤立节点
        if (nodeMap.size() > 1) {
            List<String> orphans = new ArrayList<>();
            for (String key : nodeMap.keySet()) {
                if (inDegree.get(key) == 0 && adjacency.get(key).isEmpty()) {
                    orphans.add(key);
                }
            }
            if (!orphans.isEmpty()) {
                throw new BusinessException(ErrorCode.WORKFLOW_VALIDATION_FAILED,
                        "工作流存在孤立节点（既无上游也无下游）：" + String.join(", ", orphans));
            }
        }

        // 5. 拓扑排序（Kahn 算法）
        List<String> topoOrder = topologicalSort(adjacency, inDegree);

        // 6. 分层
        List<List<String>> layers = computeLayers(adjacency, inDegree, topoOrder);

        return new ParsedDag(nodeMap, adjacency, inDegree, topoOrder, layers);
    }

    /**
     * 使用 Kahn 算法进行拓扑排序。
     *
     * <p>算法步骤：
     * <ol>
     *   <li>将入度为 0 的节点入队</li>
     *   <li>出队一个节点，加入拓扑序</li>
     *   <li>遍历其邻接节点，将对应入度减 1</li>
     *   <li>入度变 0 则入队</li>
     *   <li>重复直到队列为空</li>
     * </ol>
     *
     * @param adjacency 邻接表
     * @param inDegree  入度表（不会被修改，内部使用副本计算）
     * @return 拓扑序节点 key 列表
     */
    private static List<String> topologicalSort(Map<String, List<String>> adjacency,
                                                 Map<String, Integer> inDegree) {
        // 使用副本，不修改原始入度表
        Map<String, Integer> degree = new LinkedHashMap<>(inDegree);
        Queue<String> queue = new LinkedList<>();
        for (Map.Entry<String, Integer> entry : degree.entrySet()) {
            if (entry.getValue() == 0) {
                queue.offer(entry.getKey());
            }
        }

        List<String> topoOrder = new ArrayList<>();
        while (!queue.isEmpty()) {
            String current = queue.poll();
            topoOrder.add(current);
            for (String downstream : adjacency.get(current)) {
                int newDegree = degree.get(downstream) - 1;
                degree.put(downstream, newDegree);
                if (newDegree == 0) {
                    queue.offer(downstream);
                }
            }
        }
        return topoOrder;
    }

    /**
     * 计算分层，每层包含可并发执行的节点。
     *
     * <p>算法：
     * <ul>
     *   <li>第 0 层：入度为 0 的节点</li>
     *   <li>移除第 N 层节点后（模拟执行完），将其下游节点入度减 1</li>
     *   <li>入度变 0 的节点为第 N+1 层</li>
     * </ul>
     *
     * <p>使用拓扑序遍历保证层内节点顺序的确定性。使用入度表副本计算，
     * 不修改原始入度表。
     *
     * @param adjacency 邻接表
     * @param inDegree  原始入度表（不会被修改）
     * @param topoOrder 拓扑序（用于保证分层内节点顺序的确定性）
     * @return 分层列表
     */
    private static List<List<String>> computeLayers(Map<String, List<String>> adjacency,
                                                     Map<String, Integer> inDegree,
                                                     List<String> topoOrder) {
        // 使用副本计算，不修改原始入度表
        Map<String, Integer> remainingDegree = new LinkedHashMap<>(inDegree);
        Set<String> assigned = new HashSet<>();
        List<List<String>> layers = new ArrayList<>();

        while (assigned.size() < topoOrder.size()) {
            List<String> layer = new ArrayList<>();
            // 按拓扑序遍历，保证层内顺序确定性
            for (String node : topoOrder) {
                if (!assigned.contains(node) && remainingDegree.get(node) == 0) {
                    layer.add(node);
                    assigned.add(node);
                }
            }
            // 削减当前层节点的下游入度（模拟当前层执行完毕）
            for (String node : layer) {
                for (String downstream : adjacency.get(node)) {
                    remainingDegree.merge(downstream, -1, Integer::sum);
                }
            }
            layers.add(layer);
        }
        return layers;
    }

    /**
     * 将节点实体列表转换为节点请求 DTO 列表，用于调用 {@link DagValidator#validate}。
     *
     * @param nodes 节点实体列表
     * @return 节点请求 DTO 列表
     */
    private static List<WorkflowNodeRequest> toNodeRequests(List<WorkflowNode> nodes) {
        List<WorkflowNodeRequest> requests = new ArrayList<>();
        if (nodes == null) {
            return requests;
        }
        for (WorkflowNode node : nodes) {
            WorkflowNodeRequest req = new WorkflowNodeRequest();
            req.setNodeKey(node.getNodeKey());
            req.setAgentId(node.getAgentId());
            req.setInputStrategy(node.getInputStrategy());
            req.setInputTemplate(node.getInputTemplate());
            req.setCondition(node.getCondition());
            req.setPositionX(node.getPositionX());
            req.setPositionY(node.getPositionY());
            requests.add(req);
        }
        return requests;
    }

    /**
     * 将边实体列表转换为边请求 DTO 列表，用于调用 {@link DagValidator#validate}。
     *
     * @param edges 边实体列表
     * @return 边请求 DTO 列表
     */
    private static List<WorkflowEdgeRequest> toEdgeRequests(List<WorkflowEdge> edges) {
        List<WorkflowEdgeRequest> requests = new ArrayList<>();
        if (edges == null) {
            return requests;
        }
        for (WorkflowEdge edge : edges) {
            WorkflowEdgeRequest req = new WorkflowEdgeRequest();
            req.setSourceNodeKey(edge.getSourceNodeKey());
            req.setTargetNodeKey(edge.getTargetNodeKey());
            requests.add(req);
        }
        return requests;
    }
}
