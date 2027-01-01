package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * boundary — quvi-data's {@code _meta.ui.visibility} on a listed tool decides who may use it: a tool whose visibility
 * leaves out the model (or says something unreadable) is not in the tool list an orchestrator gets and a call of its
 * name through the relay face never reaches quvi-data, while the screen reads it through the gate as the person; a
 * tool with no word on visibility stays listed and callable.
 */
class ScreenOnlyToolsTest {

    private static final JsonNode SCHEMA = JsonMappers.DEFAULT.valueToTree(Map.of("type", "object"));

    private HttpServer server;
    private final List<String> called = new CopyOnWriteArrayList<>();
    private volatile boolean listFails;

    @BeforeEach
    void startFakeQuviDataData() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", this::handle);
        server.start();
    }

    @AfterEach
    void stopFakeQuviDataData() {
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        String method = request.path("method").asText();
        int status = 200;
        Object result = Map.of();
        if ("tools/list".equals(method)) {
            if (listFails) {
                status = 500;
            }
            result = Map.of("tools", List.of(
                    tool("lookup", null),
                    tool("both", Map.of("ui", Map.of("visibility", List.of("model", "app")))),
                    tool("PeekRows", Map.of("ui", Map.of("visibility", List.of("app")))),
                    tool("garbled", Map.of("ui", Map.of("visibility", "app"))),
                    tool("nobody", Map.of("ui", Map.of("visibility", List.of())))));
        } else if ("tools/call".equals(method)) {
            String name = request.path("params").path("name").asText();
            called.add(name);
            result = Map.of("content", List.of(Map.of("type", "text", "text", "served " + name)));
        }
        byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(
                Map.of("jsonrpc", "2.0", "id", request.get("id"), "result", result));
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(status, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private static Map<String, Object> tool(String name, Map<String, Object> meta) {
        Map<String, Object> tool = new LinkedHashMap<>();
        tool.put("name", name);
        tool.put("description", name);
        tool.put("inputSchema", SCHEMA);
        if (meta != null) {
            tool.put("_meta", meta);
        }
        return tool;
    }

    private static final class Workflow implements GateWorkflow {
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

    private URI address() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
    }

    private final Relay relay = new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-14T00:00:00Z")),
            AuditLog.none());

    private static JsonNode rpc(String method, Object params) {
        return JsonMappers.DEFAULT.valueToTree(Map.of("jsonrpc", "2.0", "id", 1, "method", method, "params", params));
    }

    @Test
    void theToolListTheModelSideGetsLeavesOutWhatTheModelMayNotSee() {
        ToolGate gate = relay.gate("owner-1", "conv-1", HttpMcpClient.stateless(address(), () -> "tok"));

        assertThat(gate.listTools()).extracting(McpToolSpec::name).containsExactly("lookup", "both");
    }

    @Test
    void aCallOfAScreenOnlyNameThroughTheRelayFaceNeverReachesQuviButTheScreenReadsIt() {
        ToolGate gate = relay.gate("owner-1", "conv-1", HttpMcpClient.stateless(address(), () -> "tok"));
        WorkflowGrant grant = relay.openWorkflow("owner-1", "conv-1", new Workflow(), gate);
        RelayFace face = new RelayFace(relay);
        String bearer = "Bearer " + grant.token();

        JsonNode listed = face.handle(bearer, rpc("tools/list", Map.of())).body().path("result").path("tools");
        assertThat(listed.findValuesAsText("name")).containsExactly("lookup", "both");

        for (String name : List.of("PeekRows", "garbled", "nobody", "invented")) {
            RelayFace.Reply reply = face.handle(bearer, rpc("tools/call", Map.of("name", name, "arguments", Map.of())));
            assertThat(reply.body().path("error").path("code").asInt()).as(name).isEqualTo(-32602);
            assertThat(reply.body().path("result").isMissingNode()).as(name).isTrue();
        }
        assertThat(called).as("none of those reached quvi").isEmpty();

        // 목록에 먼저 묻지 않은 호출도 같다 — 새 턴의 첫 호출이 목록을 건너뛰지 못한다.
        ToolGate fresh = relay.gate("owner-1", "conv-1", HttpMcpClient.stateless(address(), () -> "tok"));
        RelayFace.Reply direct = new RelayFace(relay).handle("Bearer " + relay.openWorkflow("owner-1", "conv-1",
                new Workflow(), fresh).token(), rpc("tools/call", Map.of("name", "PeekRows", "arguments", Map.of())));
        assertThat(direct.body().path("error").path("code").asInt()).isEqualTo(-32602);
        assertThat(called).isEmpty();

        RelayFace.Reply plain = face.handle(bearer, rpc("tools/call", Map.of("name", "lookup", "arguments", Map.of())));
        assertThat(plain.body().path("result").path("content").get(0).path("text").asText()).isEqualTo("served lookup");
        assertThat(called).containsExactly("lookup");

        ToolGate screen = relay.reader("ada", "conv-1", List.of(address()), () -> "tok-ada");
        assertThat(screen.read(null, "PeekRows", Map.of("sql", "SELECT 1"))).isEqualTo(
                new ToolGate.Read.Done("served PeekRows"));
        assertThat(called).containsExactly("lookup", "PeekRows");
    }

    @Test
    void whenTheListCannotBeReadACallIsNotLetThroughOnTrust() {
        ToolGate gate = relay.gate("owner-1", "conv-1", HttpMcpClient.stateless(address(), () -> "tok"));
        WorkflowGrant grant = relay.openWorkflow("owner-1", "conv-1", new Workflow(), gate);
        listFails = true;

        RelayFace.Reply reply = new RelayFace(relay).handle("Bearer " + grant.token(),
                rpc("tools/call", Map.of("name", "PeekRows", "arguments", Map.of())));

        assertThat(reply.body().path("result").path("isError").asBoolean()).isTrue();
        assertThat(called).isEmpty();
    }
}
