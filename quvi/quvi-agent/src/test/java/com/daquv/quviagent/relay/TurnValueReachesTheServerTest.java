package com.daquv.quviagent.relay;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * boundary — a tool call the model's turn makes carries the turn's value to the server it is for, made for that person, that
 * conversation, that server's own audience and the time the tool call may take; a screen's read, and a call to a server the
 * value is not made for, carry none. The model's tool call also names its turn's Workflow id, which quvi-data records on a
 * Question the call opens; a screen's read is no turn's and names none.
 *
 * Rule: SHL-C13
 */
class TurnValueReachesTheServerTest {

    private HttpServer server;
    private final List<String> turns = new CopyOnWriteArrayList<>();
    private final List<String> workflows = new CopyOnWriteArrayList<>();

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", this::handle);
        server.start();
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    private void handle(HttpExchange ex) throws IOException {
        turns.add(String.valueOf(ex.getRequestHeaders().getFirst("X-Quring-Turn")));
        workflows.add(String.valueOf(ex.getRequestHeaders().getFirst("X-Quring-Workflow-Id")));
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        Object result = Map.of("content", List.of(Map.of("type", "text", "text", "ok")));
        byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", request.get("id"), "result", result));
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private URI address() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
    }

    private Relay relay() {
        Relay relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), entry -> { });
        relay.turnTokens((person, session, audience, limit) ->
                audience.equals(address().toString()) ? "turn:" + person + ":" + session + ":" + limit : null);
        relay.callLimit(() -> Duration.ofMinutes(10));
        return relay;
    }

    @Test
    void theModelsToolCallCarriesTheValueOfItsTurn() {
        relay().gate("maker", "s-1", HttpMcpClient.stateless(address(), () -> "tok"), ToolRules.NONE, null)
                .read("wf-1", "Echo", Map.of());

        assertThat(turns).containsExactly("turn:maker:s-1:PT10M");
    }

    @Test
    void theModelsToolCallNamesItsWorkflowAndAScreensReadNamesNone() {
        ToolGate gate = relay().gate("maker", "s-1", HttpMcpClient.stateless(address(), () -> "tok"), ToolRules.NONE, null);

        gate.call(new WorkflowControl("wf-1", event -> { }), "call-1", "Echo", Map.of());
        gate.read("wf-2", "Echo", Map.of());

        assertThat(workflows).containsExactly("wf-1", "null");
    }

    @Test
    void aScreensReadCarriesNoneAndNeitherDoesAServerTheValueIsNotMadeFor() {
        relay().reader("maker", "s-1", List.of(address()), () -> "tok").read("wf-1", "Echo", Map.of());
        Relay other = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), entry -> { });
        other.turnTokens((person, session, audience, limit) -> null);
        other.gate("maker", "s-1", HttpMcpClient.stateless(address(), () -> "tok"), ToolRules.NONE, null).read("wf-1", "Echo", Map.of());

        assertThat(turns).containsExactly("null", "null");
    }
}
