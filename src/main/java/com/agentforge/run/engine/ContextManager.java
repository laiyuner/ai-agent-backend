package com.agentforge.run.engine;

import com.agentforge.workflow.entity.WorkflowNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 工作流执行上下文管理器。
 *
 * <p>维护工作流执行过程中的节点输出，聚合上游节点输出传给下游节点。
 * 节点输出存储在 Redis 中，key 格式为 {@code run:{runId}:output:{nodeKey}}，
 * TTL 为 24 小时。
 *
 * <p>上下文聚合策略（由节点的 {@code inputStrategy} 字段决定）：
 * <ul>
 *   <li>{@code ALL}：拼接所有上游节点输出，按拓扑序排列</li>
 *   <li>{@code LATEST}：取拓扑序最后一个上游节点输出（MVP 简化）</li>
 *   <li>{@code CUSTOM}：用 {@code inputTemplate} 模板渲染，
 *       {@code ${nodeKey.output}} 替换为对应节点输出</li>
 * </ul>
 *
 * <p>无上游节点时，直接返回工作流输入。
 */
@Component
public class ContextManager {

    private static final Logger log = LoggerFactory.getLogger(ContextManager.class);

    /** Redis key 模板：run:{runId}:output:{nodeKey} */
    private static final String OUTPUT_KEY_TEMPLATE = "run:%d:output:%s";

    /** Redis TTL：24 小时 */
    private static final long OUTPUT_TTL_HOURS = 24;

    /** CUSTOM 策略模板变量正则：匹配 ${nodeKey.output} */
    private static final Pattern TEMPLATE_VAR_PATTERN = Pattern.compile("\\$\\{([\\w.]+)\\}");

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;

    /**
     * 构造器注入。
     *
     * @param redisTemplate Redis 操作模板，用于存储节点输出
     * @param objectMapper  Jackson JSON 序列化器，供未来扩展使用
     */
    public ContextManager(StringRedisTemplate redisTemplate, ObjectMapper objectMapper) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
    }

    /**
     * 构建当前节点的输入上下文。
     *
     * <p>根据节点的 {@code inputStrategy} 聚合上游节点输出：
     * <ul>
     *   <li>ALL：拼接所有上游节点输出，格式为
     *       {@code 【节点A输出】\n{output}\n\n【节点B输出】\n{output}}</li>
     *   <li>LATEST：取拓扑序最后一个上游节点输出</li>
     *   <li>CUSTOM：用 {@code inputTemplate} 渲染，
     *       {@code ${nodeKey.output}} 替换为对应节点输出，匹配不到的替换为空字符串</li>
     * </ul>
     *
     * <p>无上游节点时，直接返回 {@code workflowInput}。
     *
     * @param runId         工作流执行 ID
     * @param nodeKey       当前节点 key
     * @param parsedDag     解析后的 DAG
     * @param workflowInput 工作流输入
     * @return 当前节点的输入上下文文本
     */
    public String buildContext(Long runId, String nodeKey, ParsedDag parsedDag, String workflowInput) {
        List<String> upstreams = getUpstreamsInTopoOrder(nodeKey, parsedDag);

        if (upstreams.isEmpty()) {
            return workflowInput;
        }

        WorkflowNode node = parsedDag.getNodes().get(nodeKey);
        String strategy = node.getInputStrategy();

        if ("LATEST".equals(strategy)) {
            return buildLatestContext(runId, upstreams);
        } else if ("CUSTOM".equals(strategy)) {
            return buildCustomContext(runId, node.getInputTemplate());
        } else {
            return buildAllContext(runId, upstreams);
        }
    }

    /**
     * 记录节点输出到 Redis。
     *
     * <p>存储 key 为 {@code run:{runId}:output:{nodeKey}}，TTL 为 24 小时。
     *
     * @param runId   工作流执行 ID
     * @param nodeKey 节点 key
     * @param output  节点输出文本
     */
    public void recordNodeOutput(Long runId, String nodeKey, String output) {
        String key = buildOutputKey(runId, nodeKey);
        redisTemplate.opsForValue().set(key, output, OUTPUT_TTL_HOURS, TimeUnit.HOURS);
        log.debug("记录节点输出: runId={}, nodeKey={}, outputLength={}", runId, nodeKey, output.length());
    }

    /**
     * 获取节点的输出（供下游聚合用）。
     *
     * @param runId   工作流执行 ID
     * @param nodeKey 节点 key
     * @return 节点输出文本，不存在时返回 null
     */
    public String getNodeOutput(Long runId, String nodeKey) {
        String key = buildOutputKey(runId, nodeKey);
        return redisTemplate.opsForValue().get(key);
    }

    // ============ 私有方法 ============

    /**
     * 获取上游节点列表（按拓扑序排列）。
     *
     * <p>{@link ParsedDag#getUpstream} 返回的上游节点顺序取决于邻接表构建过程，
     * 不保证拓扑序。此处通过过滤 {@link ParsedDag#getTopoOrder} 确保上游节点
     * 按拓扑序排列。
     */
    private List<String> getUpstreamsInTopoOrder(String nodeKey, ParsedDag parsedDag) {
        List<String> upstreams = parsedDag.getUpstream(nodeKey);
        if (upstreams.isEmpty()) {
            return Collections.emptyList();
        }
        Set<String> upstreamSet = new LinkedHashSet<>(upstreams);
        List<String> ordered = new ArrayList<>();
        for (String key : parsedDag.getTopoOrder()) {
            if (upstreamSet.contains(key)) {
                ordered.add(key);
            }
        }
        return ordered;
    }

    /**
     * ALL 策略：拼接所有上游节点输出。
     *
     * <p>格式：{@code 【节点A输出】\n{output}\n\n【节点B输出】\n{output}}
     * 不存在的输出视为空字符串。
     */
    private String buildAllContext(Long runId, List<String> upstreams) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < upstreams.size(); i++) {
            String upstreamKey = upstreams.get(i);
            String output = getNodeOutput(runId, upstreamKey);
            if (output == null) {
                output = "";
            }
            if (i > 0) {
                sb.append("\n\n");
            }
            sb.append("【").append(upstreamKey).append("输出】\n").append(output);
        }
        return sb.toString();
    }

    /**
     * LATEST 策略：取拓扑序最后一个上游节点输出。
     *
     * <p>MVP 简化实现：取拓扑序最后一个上游，而非按实际完成时间判断。
     */
    private String buildLatestContext(Long runId, List<String> upstreams) {
        String lastUpstream = upstreams.get(upstreams.size() - 1);
        String output = getNodeOutput(runId, lastUpstream);
        return output != null ? output : "";
    }

    /**
     * CUSTOM 策略：用 inputTemplate 渲染。
     *
     * <p>正则 {@code \$\{([\w.]+)\}} 匹配 {@code ${nodeKey.output}}，
     * 提取 nodeKey 后从 Redis 获取输出进行替换。
     * 匹配不到的替换为空字符串。
     */
    private String buildCustomContext(Long runId, String inputTemplate) {
        if (inputTemplate == null || inputTemplate.isBlank()) {
            return "";
        }
        Matcher matcher = TEMPLATE_VAR_PATTERN.matcher(inputTemplate);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String placeholder = matcher.group(1);
            String nodeKey = placeholder.split("\\.")[0];
            String output = getNodeOutput(runId, nodeKey);
            matcher.appendReplacement(result, output != null ? Matcher.quoteReplacement(output) : "");
        }
        matcher.appendTail(result);
        return result.toString();
    }

    /**
     * 构建 Redis 输出 key。
     *
     * @param runId   工作流执行 ID
     * @param nodeKey 节点 key
     * @return Redis key {@code run:{runId}:output:{nodeKey}}
     */
    private String buildOutputKey(Long runId, String nodeKey) {
        return String.format(OUTPUT_KEY_TEMPLATE, runId, nodeKey);
    }
}
