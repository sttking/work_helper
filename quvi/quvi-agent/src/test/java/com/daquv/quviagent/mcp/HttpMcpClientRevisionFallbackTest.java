package com.daquv.quviagent.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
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
 * boundary — a registered server that does not speak the stateless revision answers it 400 with a plain body; quring then
 * speaks the initialize revision to it, sends the refused request again that way, and keeps to it. A 400 carrying a JSON-RPC
 * body comes from a server that speaks the revision and refused the request, and is a failure, not a fallback.
 *
 * Rule: AGH-I29
 */
class HttpMcpClientRevisionFallbackTest {

    private HttpServer server;
    private final List<String> seen = new CopyOnWriteArrayList<>();
    private volatile boolean jsonRefusal;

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

    // A server of the initialize revisions only, as one that predates 2026-07-28 behaves.
    private void handle(HttpExchange ex) throws IOException {
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        String method = request.path("method").asText();
        String version = String.valueOf(ex.getRequestHeaders().getFirst("MCP-Protocol-Version"));
        seen.add(method + "@" + version);
        if ("2026-07-28".equals(version)) {
            if (jsonRefusal) {
                send(ex, 400, "application/json", JsonMappers.DEFAULT.writeValueAsString(Map.of("jsonrpc", "2.0",
                        "id", request.get("id"), "error", Map.of("code", -32602, "message", "bad params"))));
            } else {
                send(ex, 400, "text/plain", "unsupported protocol version");
            }
            return;
        }
        if (!request.has("id")) {
            send(ex, 202, "text/plain", "");
            return;
        }
        Object result = switch (method) {
            case "initialize" -> Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of(),
                    "serverInfo", Map.of("name", "fused"), "instructions", "use the tools");
            case "tools/list" -> Map.of("tools", List.of(Map.of("name", "AskData", "inputSchema", Map.of("type", "object"))));
            default -> Map.of();
        };
        if ("initialize".equals(method)) {
            ex.getResponseHeaders().add("Mcp-Session-Id", "s-1");
        }
        send(ex, 200, "application/json", JsonMappers.DEFAULT.writeValueAsString(Map.of("jsonrpc", "2.0",
                "id", request.get("id"), "result", result)));
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = ex.getResponseBody()) {
                out.write(bytes);
            }
        }
        ex.close();
    }

    private HttpMcpClient client() {
        return HttpMcpClient.stateless(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp"), () -> "tok");
    }

    @Test
    void aPlainRefusalOfTheStatelessRevisionFallsBackToInitializeAndStaysThere() {
        HttpMcpClient client = client();

        assertThat(client.listTools()).extracting(McpToolSpec::name).containsExactly("AskData");
        assertThat(client.listTools()).extracting(McpToolSpec::name).containsExactly("AskData");

        assertThat(seen).containsExactly("tools/list@2026-07-28", "initialize@null",
                "notifications/initialized@2025-06-18", "tools/list@2025-06-18", "tools/list@2025-06-18");
    }

    @Test
    void theInstructionsComeFromInitializeAfterTheFallback() {
        HttpMcpClient client = client();

        assertThat(client.serverName()).isEqualTo("fused");
        assertThat(seen).first().isEqualTo("server/discover@2026-07-28");
        assertThat(seen).contains("initialize@null").doesNotContain("server/discover@2025-06-18");
    }

    @Test
    void aJsonRpcRefusalIsAFailureNotAFallback() {
        jsonRefusal = true;

        assertThatThrownBy(() -> client().listTools()).isInstanceOf(McpClientException.class);
        assertThat(seen).containsExactly("tools/list@2026-07-28");
    }
}
