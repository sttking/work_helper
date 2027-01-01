package com.daquv.quviagent.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * boundary — a client made for each turn and server costs no selector thread of its own, and each still speaks with its own
 * person's token over the transport they share.
 */
class HttpMcpClientSharedTransportTest {

    private static final int CLIENTS = 40;

    private HttpServer server;
    private final List<String> tokens = new CopyOnWriteArrayList<>();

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
        tokens.add(ex.getRequestHeaders().getFirst("Authorization"));
        byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", request.get("id"), "result",
                Map.of("serverInfo", Map.of("name", "demo"))));
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
        ex.close();
    }

    // 스레드는 만든 스레드의 그룹에 든다. JVM 전체를 세면 앞선 시험이 남긴 배경 작업(EndpointHealth 의 점검 등)이 그 사이 만든 것까지 든다.
    private static List<String> selectorsMadeBy(Runnable work) throws InterruptedException {
        ThreadGroup group = new ThreadGroup("shared-transport-test");
        AtomicReference<Throwable> failure = new AtomicReference<>();
        Thread caller = new Thread(group, work, "shared-transport-caller");
        caller.setUncaughtExceptionHandler((t, e) -> failure.set(e));
        caller.start();
        caller.join();
        assertThat(failure.get()).isNull();
        return Thread.getAllStackTraces().keySet().stream().filter(t -> t.getThreadGroup() == group).map(Thread::getName)
                .filter(name -> name.matches("HttpClient-\\d+-SelectorManager")).toList();
    }

    @Test
    void manyClientsShareOneSelectorAndKeepTheirOwnTokens() throws InterruptedException {
        URI address = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
        HttpMcpClient.stateless(address, () -> "first").serverName();
        List<HttpMcpClient> held = new ArrayList<>();
        List<String> expected = new ArrayList<>(List.of("Bearer first"));

        List<String> made = selectorsMadeBy(() -> {
            for (int i = 0; i < CLIENTS; i++) {
                String token = "tok-" + i;
                HttpMcpClient client = HttpMcpClient.stateless(address, () -> token);
                held.add(client);
                client.serverName();
                expected.add("Bearer " + token);
            }
        });

        assertThat(made).isEmpty();
        assertThat(held).hasSize(CLIENTS);
        assertThat(tokens).containsExactlyElementsOf(expected);
    }
}
