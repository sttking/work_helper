package com.daquv.quviagent.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * boundary — a tool call that was opened with a turn carries that turn's value to the server it is for, named by the server's own
 * audience; a call opened without one, or for a server the value is not made for, carries none.
 *
 * Rule: SHL-C13
 */
class HttpMcpClientTurnHeaderTest {

    private HttpServer server;
    private final List<String> turns = new CopyOnWriteArrayList<>();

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
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        turns.add(String.valueOf(ex.getRequestHeaders().getFirst("X-Quring-Turn")));
        byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", request.get("id"), "result",
                Map.of("serverInfo", Map.of("name", "demo"))));
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
        ex.close();
    }

    private String address() {
        return "http://127.0.0.1:" + server.getAddress().getPort() + "/mcp";
    }

    private HttpMcpClient client() {
        return HttpMcpClient.stateless(URI.create(address()), () -> "tok");
    }

    @Test
    void theServerGetsTheTurnValueMadeForItsAudience() {
        try (McpCall call = McpCall.open(audience -> audience.equals(address()) ? "turn-for-this-server" : null)) {
            client().serverName();
        }

        assertThat(turns).containsExactly("turn-for-this-server");
    }

    @Test
    void aCallOpenedWithoutATurnOrForAnotherServerCarriesNone() {
        try (McpCall call = McpCall.open()) {
            client().serverName();
        }
        try (McpCall call = McpCall.open(audience -> null)) {
            client().serverName();
        }
        try (McpCall call = McpCall.open(audience -> {
            throw new IllegalStateException("the registry is down");
        })) {
            client().serverName();
        }
        client().serverName();

        assertThat(turns).containsExactly("null", "null", "null", "null");
    }
}
