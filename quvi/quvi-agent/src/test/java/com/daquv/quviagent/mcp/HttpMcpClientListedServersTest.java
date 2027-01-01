package com.daquv.quviagent.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.fixture.RefusingPort;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * boundary — an MCP Server address that lists several servers is called at the first one that can be reached, within the same
 * call; a session stays with the server that opened it and is opened anew on the next one when that server is gone; a server
 * that answered, whatever it answered, is not passed over for another. One address that only holds a comma is one server.
 *
 * Rule: ET-I6, ET-I7
 */
class HttpMcpClientListedServersTest {

    private final List<Server> started = new ArrayList<>();

    @AfterEach
    void stop() {
        started.forEach(s -> s.http.stop(0));
    }

    private final class Server {
        final HttpServer http;
        final List<String> seen = new CopyOnWriteArrayList<>();
        final String name;
        final boolean sessions;
        volatile int status = 200;

        Server(String name, boolean sessions) throws IOException {
            this.name = name;
            this.sessions = sessions;
            http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            http.createContext("/mcp", this::handle);
            http.start();
            started.add(this);
        }

        URI address() {
            return URI.create("http://127.0.0.1:" + http.getAddress().getPort() + "/mcp");
        }

        private void handle(HttpExchange ex) throws IOException {
            JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
            String method = request.path("method").asText();
            String session = ex.getRequestHeaders().getFirst("Mcp-Session-Id");
            seen.add(method + (session == null ? "" : "@" + session));
            if (sessions && "2026-07-28".equals(ex.getRequestHeaders().getFirst("MCP-Protocol-Version"))) {
                send(ex, 400, "unsupported protocol version");
                return;
            }
            if (status != 200 || !request.has("id")) {
                send(ex, status != 200 ? status : 202, "");
                return;
            }
            if ("initialize".equals(method)) {
                ex.getResponseHeaders().add("Mcp-Session-Id", "s-" + name);
            }
            send(ex, 200, JsonMappers.DEFAULT.writeValueAsString(Map.of("jsonrpc", "2.0", "id", request.get("id"),
                    "result", Map.of("tools", List.of(Map.of("name", name, "inputSchema", Map.of("type", "object")))))));
        }

        private void send(HttpExchange ex, int code, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(code, bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream out = ex.getResponseBody()) {
                    out.write(bytes);
                }
            }
            ex.close();
        }
    }

    private static HttpMcpClient client(URI... listed) {
        return HttpMcpClient.stateless("erp", List.of(listed), () -> "tok", null);
    }

    private static List<String> tools(HttpMcpClient client) {
        return client.listTools().stream().map(McpToolSpec::name).toList();
    }

    @Test
    void theCallGoesToTheFirstListedServerAndToTheNextOnlyWhenItCannotBeReached() throws IOException {
        Server a = new Server("a", false);
        Server b = new Server("b", false);

        assertThat(tools(client(a.address(), b.address()))).containsExactly("a");
        assertThat(b.seen).isEmpty();

        URI down = URI.create("http://127.0.0.1:" + RefusingPort.take() + "/mcp");
        assertThat(tools(client(down, b.address()))).containsExactly("b");
        assertThatThrownBy(() -> client(down).listTools()).isInstanceOf(McpClientException.class);
    }

    @Test
    void aServerThatAnsweredIsNotPassedOverWithinTheCall() throws IOException {
        Server a = new Server("a", false);
        Server b = new Server("b", false);
        a.status = 500;

        assertThatThrownBy(() -> client(a.address(), b.address()).listTools()).isInstanceOf(McpClientException.class);
        assertThat(a.seen).hasSize(1);
        assertThat(b.seen).as("the request may have run").isEmpty();
    }

    @Test
    void aSessionStaysWithItsServerAndIsOpenedOnTheNextWhenThatServerIsGone() throws IOException {
        Server a = new Server("a", true);
        Server b = new Server("b", true);
        HttpMcpClient client = client(a.address(), b.address());
        assertThat(tools(client)).containsExactly("a");
        assertThat(tools(client)).containsExactly("a");
        assertThat(b.seen).isEmpty();

        a.http.stop(0);

        assertThat(tools(client)).containsExactly("b");
        assertThat(b.seen).as("no session of another server").containsExactly("initialize",
                "notifications/initialized@s-b", "tools/list@s-b");
    }

    @Test
    void anAddressIsAListOnlyWhenEveryPieceIsAnAddress() {
        assertThat(McpEndpoints.parse(" https://a.example/mcp, https://b.example/mcp https://a.example/mcp "))
                .containsExactly("https://a.example/mcp", "https://b.example/mcp");
        assertThat(McpEndpoints.parse("https://a.example/mcp,https://b.example/mcp")).hasSize(2);
        assertThat(McpEndpoints.parse("https://a.example/mcp?tools=x,y")).containsExactly("https://a.example/mcp?tools=x,y");
    }
}
