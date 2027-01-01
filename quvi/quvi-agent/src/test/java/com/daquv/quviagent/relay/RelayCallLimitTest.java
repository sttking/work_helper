package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.support.StaticListableBeanFactory;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.identity.InquiryPurposeHolds;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.runtime.loop.LoopGuard;
import com.daquv.quviagent.runtime.loop.LoopTuning;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * incident — 2026-12-30: an orchestrator that calls its tools through the relay waited an hour for a server that had stopped
 * answering, though the deployment sets how long one tool call may run: only the self-run loop kept that limit.
 *
 * Rule: AGH-I36
 */
class RelayCallLimitTest {

    private HttpServer server;
    private ExecutorService handlers;
    private final CountDownLatch stopped = new CountDownLatch(1);

    @BeforeEach
    void start() throws IOException {
        handlers = Executors.newCachedThreadPool();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.setExecutor(handlers);
        server.createContext("/mcp", this::handle);
        server.start();
    }

    @AfterEach
    void stop() {
        stopped.countDown();
        server.stop(0);
        handlers.shutdownNow();
    }

    // The list is answered; a call gets its headers and then nothing.
    private void handle(HttpExchange ex) throws IOException {
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        ex.getResponseHeaders().add("Content-Type", "application/json");
        if ("tools/list".equals(request.path("method").asText())) {
            byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", request.get("id"), "result",
                    Map.of("tools", List.of(Map.of("name", "screens", "inputSchema", Map.of("type", "object"))))));
            ex.sendResponseHeaders(200, body.length);
            ex.getResponseBody().write(body);
            ex.close();
            return;
        }
        ex.sendResponseHeaders(200, 0);
        ex.getResponseBody().flush();
        try {
            stopped.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Relay relay(int toolTimeoutSeconds) {
        LoopTuning tuning = new LoopTuning(0, 3, 5, 0.8, LoopGuard.DEFAULT, null, null, null, null, null, toolTimeoutSeconds);
        StaticListableBeanFactory beans = new StaticListableBeanFactory(Map.of("tuning", (LoopTuning.Source) () -> tuning));
        return new RelayConfig().relay(new InMemoryWorkflowTokenStore(), AuditLog.none(),
                beans.getBeanProvider(ConfirmationBroker.class), beans.getBeanProvider(InquiryPurposeHolds.class),
                beans.getBeanProvider(TurnTokens.class), beans.getBeanProvider(CardScreens.class),
                beans.getBeanProvider(PcFileReads.class), beans.getBeanProvider(OpenableAddresses.class),
                beans.getBeanProvider(LoopTuning.Source.class));
    }

    @Test
    @Timeout(value = 30, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
    void aServerThatStopsAnsweringEndsAtTheDeploymentsLimitOfOneToolCall() {
        Relay relay = relay(1);
        URI address = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
        ToolGate gate = relay.gate("ada", "conv-1", HttpMcpClient.stateless(address, () -> "tok"), ToolRules.NONE, null);
        WorkflowGrant grant = relay.openWorkflow("ada", "conv-1", new Turn(), gate);

        JsonNode result = new RelayFace(relay).handle("Bearer " + grant.token(), JsonMappers.DEFAULT.valueToTree(
                Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/call", "params", Map.of("name", "screens")))).body().path("result");

        assertThat(result.path("isError").asBoolean()).isTrue();
        assertThat(ToolResponse.errorMessage(result.path("content").get(0).path("text").asText())).contains("응답을 멈췄거나");
    }

    private static final class Turn implements GateWorkflow {
        @Override
        public String workflowId() {
            return "turn-1";
        }

        @Override
        public boolean isCancelled() {
            return false;
        }

        @Override
        public void emit(OrchestratorEvent event) {
        }

        @Override
        public String modelNote(String toolCallId) {
            return null;
        }
    }
}
