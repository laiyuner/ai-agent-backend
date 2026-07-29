package com.agentforge.run.engine;

import com.agentforge.workflow.entity.WorkflowNode;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 解析后的 DAG（有向无环图），包含拓扑序、分层和邻接表信息。
 *
 * <p>由 {@link DagParser#parse} 解析工作流节点和边后生成，供分层并发调度器使用。
 *
 * <p>不可变对象：所有字段在构造后不可修改。邻接表和分层列表均做了防御性拷贝，
 * 外部无法通过引用修改内部状态。
 *
 * <p>核心数据：
 * <ul>
 *   <li>{@code nodes}：节点 key 到节点配置的映射</li>
 *   <li>{@code adjacency}：邻接表，节点 key 到其所有下游节点 key 列表的映射</li>
 *   <li>{@code inDegree}：入度表，节点 key 到入度的映射</li>
 *   <li>{@code topoOrder}：拓扑序，所有节点的线性序列</li>
 *   <li>{@code layers}：分层列表，每层包含可并发执行的节点 key</li>
 * </ul>
 */
public class ParsedDag {

    /** 节点 key -> 节点配置 */
    private final Map<String, WorkflowNode> nodes;

    /** 节点 key -> 下游节点 key 列表（邻接表） */
    private final Map<String, List<String>> adjacency;

    /** 节点 key -> 入度 */
    private final Map<String, Integer> inDegree;

    /** 拓扑序（所有节点的线性序列） */
    private final List<String> topoOrder;

    /** 分层（每层可并发执行） */
    private final List<List<String>> layers;

    /** 逆向邻接表（节点 key -> 上游节点 key 列表），用于 getUpstream 查询 */
    private final Map<String, List<String>> reverseAdjacency;

    /**
     * 构造解析后的 DAG。
     *
     * <p>对所有集合做防御性拷贝以确保不可变性。邻接表和入度表使用
     * {@link LinkedHashMap} 保持节点插入顺序，保证分层和拓扑序的确定性。
     *
     * @param nodes     节点配置映射
     * @param adjacency 邻接表
     * @param inDegree  入度表
     * @param topoOrder 拓扑序
     * @param layers    分层列表
     */
    public ParsedDag(Map<String, WorkflowNode> nodes,
                     Map<String, List<String>> adjacency,
                     Map<String, Integer> inDegree,
                     List<String> topoOrder,
                     List<List<String>> layers) {
        // 节点配置：浅拷贝 + 不可变包装
        this.nodes = Collections.unmodifiableMap(new LinkedHashMap<>(nodes));

        // 邻接表：深拷贝 + 不可变包装，同时构建逆向邻接表
        Map<String, List<String>> adjCopy = new LinkedHashMap<>();
        Map<String, List<String>> revAdj = new LinkedHashMap<>();
        for (String key : this.nodes.keySet()) {
            List<String> downstream = adjacency.getOrDefault(key, Collections.emptyList());
            adjCopy.put(key, List.copyOf(downstream));
            revAdj.put(key, new ArrayList<>());
        }
        // 构建逆向邻接表：遍历邻接表，将 source 加入 target 的上游列表
        for (Map.Entry<String, List<String>> entry : adjCopy.entrySet()) {
            for (String target : entry.getValue()) {
                revAdj.get(target).add(entry.getKey());
            }
        }
        // 逆向邻接表转为不可变
        Map<String, List<String>> revAdjFinal = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : revAdj.entrySet()) {
            revAdjFinal.put(entry.getKey(), List.copyOf(entry.getValue()));
        }
        this.adjacency = Collections.unmodifiableMap(adjCopy);
        this.reverseAdjacency = Collections.unmodifiableMap(revAdjFinal);

        // 入度表：浅拷贝 + 不可变包装
        this.inDegree = Collections.unmodifiableMap(new LinkedHashMap<>(inDegree));

        // 拓扑序：拷贝
        this.topoOrder = List.copyOf(topoOrder);

        // 分层：深拷贝每一层
        List<List<String>> layersCopy = new ArrayList<>();
        for (List<String> layer : layers) {
            layersCopy.add(List.copyOf(layer));
        }
        this.layers = List.copyOf(layersCopy);
    }

    /**
     * 获取节点配置映射。
     *
     * @return 不可变的节点 key -> 节点配置映射
     */
    public Map<String, WorkflowNode> getNodes() {
        return nodes;
    }

    /**
     * 获取邻接表。
     *
     * @return 不可变的节点 key -> 下游节点 key 列表映射
     */
    public Map<String, List<String>> getAdjacency() {
        return adjacency;
    }

    /**
     * 获取入度表。
     *
     * @return 不可变的节点 key -> 入度映射
     */
    public Map<String, Integer> getInDegree() {
        return inDegree;
    }

    /**
     * 获取拓扑序。
     *
     * @return 不可变的拓扑序节点 key 列表
     */
    public List<String> getTopoOrder() {
        return topoOrder;
    }

    /**
     * 获取分层列表。
     *
     * @return 不可变的分层列表，每层为可并发执行的节点 key 列表
     */
    public List<List<String>> getLayers() {
        return layers;
    }

    /**
     * 获取指定节点的上游节点列表。
     *
     * @param nodeKey 节点 key
     * @return 上游节点 key 列表（不可变），无上游时返回空列表
     */
    public List<String> getUpstream(String nodeKey) {
        return reverseAdjacency.getOrDefault(nodeKey, Collections.emptyList());
    }

    /**
     * 获取分层数量。
     *
     * @return 分层数
     */
    public int getLayerCount() {
        return layers.size();
    }

    /**
     * 获取节点总数。
     *
     * @return 节点总数
     */
    public int getTotalNodeCount() {
        return nodes.size();
    }
}
