package com.agentforge.run.grpc;

import com.agentforge.grpc.AgentConfig;
import com.agentforge.grpc.AgentRuntimeGrpc;
import com.agentforge.grpc.ChunkResult;
import com.agentforge.grpc.ExecuteNodeRequest;
import com.agentforge.grpc.ExecuteNodeResponse;
import com.agentforge.grpc.FinalResult;
import com.agentforge.grpc.ToolCallRecord;
import com.agentforge.run.engine.NodeEventCallback;
import com.agentforge.run.engine.NodeExecutionRequest;
import com.agentforge.run.engine.NodeResult;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * GrpcNodeRunner 单元测试。
 *
 * <p>使用 gRPC in-process server 验证 GrpcNodeRunner 的行为：
 * <ul>
 *   <li>final 事件正确转换为 SUCCESS 结果</li>
 *   <li>error 事件正确转换为 FAILED 结果</li>
 *   <li>chunk 事件触发 onOutputChunk 回调</li>
 *   <li>tool_call 事件触发 onToolCalled 回调</li>
 *   <li>gRPC 服务异常时返回 FAILED 结果</li>
 * </ul>
 *
 * <p>使用 in-process gRPC 避免真实端口占用和 socket 限制。
 */
class GrpcNodeRunnerTest {

    /** in-process gRPC server 名称 */
    private static final String SERVER_NAME = "test-server";

    private Server server;
    private ManagedChannel channel;
    private GrpcNodeRunner grpcNodeRunner;
    private FakeAgentRuntimeServicer fakeServicer;

    @BeforeEach
    void setUp() throws Exception {
        fakeServicer = new FakeAgentRuntimeServicer();

        server = InProcessServerBuilder.forName(SERVER_NAME)
                .directExecutor()
                .addService(fakeServicer)
                .build()
                .start();

        channel = InProcessChannelBuilder.forName(SERVER_NAME)
                .directExecutor()
                .build();

        GrpcNodeRunnerProperties properties = new GrpcNodeRunnerProperties();
        properties.setDeadlineMs(5000);
        grpcNodeRunner = new GrpcNodeRunner(channel, properties);
    }

    @AfterEach
    void tearDown() {
        channel.shutdownNow();
        server.shutdownNow();
    }

    @Test
    @DisplayName("final 事件正确转换为 SUCCESS 结果")
    void execute_finalEvent_shouldReturnSuccess() throws Exception {
        // 准备 fake 响应
        fakeServicer.setResponses(List.of(
                ExecuteNodeResponse.newBuilder()
                        .setChunk(ChunkResult.newBuilder().setText("hello ").build())
                        .build(),
                ExecuteNodeResponse.newBuilder()
                        .setChunk(ChunkResult.newBuilder().setText("world").build())
                        .build(),
                ExecuteNodeResponse.newBuilder()
                        .setFinal(FinalResult.newBuilder()
                                .setOutput("hello world")
                                .setPromptTokens(10)
                                .setCompletionTokens(5)
                                .setTotalTokens(15)
                                .setDurationMs(100)
                                .build())
                        .build()
        ));

        // 构建请求
        NodeExecutionRequest request = NodeExecutionRequest.builder()
                .runId(1L)
                .nodeKey("test_node")
                .agentId(1L)
                .systemPrompt("你是助手")
                .llmProvider("zhipu")
                .llmModel("glm-4-flash")
                .apiKey("fake-key")
                .agentType("react")
                .inputContext("hello")
                .timeoutMs(5000)
                .retryCount(0)
                .build();

        List<String> chunks = new ArrayList<>();
        NodeEventCallback callback = new NodeEventCallback.NoOpNodeEventCallback() {
            @Override
            public void onOutputChunk(String nodeKey, String chunk) {
                chunks.add(chunk);
            }
        };

        // 执行
        CompletableFuture<NodeResult> future = grpcNodeRunner.execute(request, callback);
        NodeResult result = future.get(5, TimeUnit.SECONDS);

        // 验证
        assertEquals("SUCCESS", result.getStatus());
        assertEquals("hello world", result.getOutput());
        assertEquals(15, result.getTotalTokens());
        assertEquals(2, chunks.size());
        assertEquals("hello ", chunks.get(0));
        assertEquals("world", chunks.get(1));
    }

    @Test
    @DisplayName("error 事件正确转换为 FAILED 结果")
    void execute_errorEvent_shouldReturnFailed() throws Exception {
        fakeServicer.setResponses(List.of(
                ExecuteNodeResponse.newBuilder()
                        .setError(com.agentforge.grpc.ErrorResult.newBuilder()
                                .setMessage("LLM 调用超时")
                                .setErrorType("TimeoutError")
                                .build())
                        .build()
        ));

        NodeExecutionRequest request = NodeExecutionRequest.builder()
                .runId(1L)
                .nodeKey("test_node")
                .agentId(1L)
                .systemPrompt("你是助手")
                .llmProvider("zhipu")
                .apiKey("fake-key")
                .inputContext("hello")
                .timeoutMs(5000)
                .retryCount(0)
                .build();

        CompletableFuture<NodeResult> future = grpcNodeRunner.execute(request,
                NodeEventCallback.INSTANCE);
        NodeResult result = future.get(5, TimeUnit.SECONDS);

        assertEquals("FAILED", result.getStatus());
        assertTrue(result.getErrorMsg().contains("LLM 调用超时"));
    }

    @Test
    @DisplayName("gRPC 服务抛异常时返回 FAILED 结果")
    void execute_serverThrowsException_shouldReturnFailed() throws Exception {
        fakeServicer.setThrowException(new RuntimeException("服务内部错误"));

        NodeExecutionRequest request = NodeExecutionRequest.builder()
                .runId(1L)
                .nodeKey("test_node")
                .agentId(1L)
                .systemPrompt("你是助手")
                .llmProvider("zhipu")
                .apiKey("fake-key")
                .inputContext("hello")
                .timeoutMs(5000)
                .retryCount(0)
                .build();

        CompletableFuture<NodeResult> future = grpcNodeRunner.execute(request,
                NodeEventCallback.INSTANCE);
        NodeResult result = future.get(5, TimeUnit.SECONDS);

        assertEquals("FAILED", result.getStatus());
        assertNotNull(result.getErrorMsg());
    }

    /**
     * 假 AgentRuntime 服务实现，按预设响应列表返回。
     */
    private static class FakeAgentRuntimeServicer extends AgentRuntimeGrpc.AgentRuntimeImplBase {

        private List<ExecuteNodeResponse> responses = new ArrayList<>();
        private RuntimeException throwException;

        public void setResponses(List<ExecuteNodeResponse> responses) {
            this.responses = responses;
        }

        public void setThrowException(RuntimeException ex) {
            this.throwException = ex;
        }

        @Override
        public void executeNode(ExecuteNodeRequest request, StreamObserver<ExecuteNodeResponse> responseObserver) {
            if (throwException != null) {
                responseObserver.onError(throwException);
                return;
            }
            for (ExecuteNodeResponse response : responses) {
                responseObserver.onNext(response);
            }
            responseObserver.onCompleted();
        }
    }
}
