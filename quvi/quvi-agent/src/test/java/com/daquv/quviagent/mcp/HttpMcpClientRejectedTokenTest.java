package com.daquv.quviagent.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
 * boundary — a server's 401 on a token the supplier can replace is sent again once with the replacement; no replacement, the
 * same token back, or a second 401 stays an authentication failure, and a consent requirement from the supplier reaches the caller.
 */
class HttpMcpClientRejectedTokenTest {

    private HttpServer server;
    private final List<String> bearers = new CopyOnWriteArrayList<>();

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
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        bearers.add(String.valueOf(auth));
        boolean live = "Bearer live".equals(auth);
        byte[] body = live ? JsonMappers.DEFAULT.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", request.get("id"),
                "result", Map.of("serverInfo", Map.of("name", "demo")))) : new byte[0];
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(live ? 200 : 401, live ? body.length : -1);
        if (live) {
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        }
        ex.close();
    }

    private HttpMcpClient client(RejectableToken token) {
        return HttpMcpClient.stateless(URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp"), token);
    }

    private static RejectableToken token(String first, String replacement) {
        return new RejectableToken() {
            @Override
            public String get() {
                return first;
            }

            @Override
            public String rejected(String sent) {
                return replacement;
            }
        };
    }

    @Test
    void aRejectedTokenIsReplacedAndSentOnce() {
        assertThat(client(token("dead", "live")).serverName()).isEqualTo("demo");
        assertThat(bearers).containsExactly("Bearer dead", "Bearer live");
    }

    @Test
    void aSecondRejectionIsAnAuthenticationFailure() {
        assertThatThrownBy(() -> client(token("dead", "dead-too")).serverName()).isInstanceOf(McpClientException.class)
                .satisfies(e -> assertThat(((McpClientException) e).httpStatus()).isEqualTo(401));
        assertThat(bearers).containsExactly("Bearer dead", "Bearer dead-too");
    }

    @Test
    void withoutAReplacementTheRejectionStands() {
        assertThatThrownBy(() -> client(token("dead", null)).serverName()).isInstanceOf(McpClientException.class);
        assertThat(bearers).containsExactly("Bearer dead");
    }

    @Test
    void aConsentRequirementFromTheSupplierReachesTheCaller() {
        RejectableToken gone = new RejectableToken() {
            @Override
            public String get() {
                return "dead";
            }

            @Override
            public String rejected(String sent) {
                throw new McpConsentRequired("demo", "https://quring.example/authorize?ticket=t");
            }
        };
        assertThatThrownBy(() -> client(gone).serverName()).isInstanceOf(McpConsentRequired.class);
    }

    @Test
    void aPlainSupplierIsNotSentAgain() {
        assertThatThrownBy(() -> HttpMcpClient.stateless(
                URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp"), () -> "dead").serverName())
                .isInstanceOf(McpClientException.class);
        assertThat(bearers).containsExactly("Bearer dead");
    }
}
