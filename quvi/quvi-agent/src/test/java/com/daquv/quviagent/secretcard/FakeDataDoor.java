package com.daquv.quviagent.secretcard;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;

import com.sun.net.httpserver.HttpServer;

/**
 * The data server's secret-card door as a local HTTP server: records what reached it and answers what the test says.
 * {@code /health} is answered apart and not recorded: once a data server has been listed with a second address,
 * {@code EndpointHealth} asks each of them there from its own thread, at a time no test decides, also after the test that
 * listed them is over.
 */
final class FakeDataDoor implements AutoCloseable {

    record Received(String method, String target, String authorization, String contentType, String body) {
    }

    record Reply(int status, String body) {
    }

    private final HttpServer server;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private volatile Function<Received, Reply> answer = r -> new Reply(200, "{\"success\":true}");

    FakeDataDoor() {
        try {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        server.createContext("/health", exchange -> {
            exchange.sendResponseHeaders(200, -1);
            exchange.close();
        });
        server.createContext("/", exchange -> {
            String target = exchange.getRequestURI().getRawPath()
                    + (exchange.getRequestURI().getRawQuery() == null ? "" : "?" + exchange.getRequestURI().getRawQuery());
            Received in = new Received(exchange.getRequestMethod(), target,
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Content-Type"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            received.add(in);
            Reply out = answer.apply(in);
            byte[] bytes = out.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(out.status(), bytes.length == 0 ? -1 : bytes.length);
            if (bytes.length > 0) {
                try (OutputStream body = exchange.getResponseBody()) {
                    body.write(bytes);
                }
            }
            exchange.close();
        });
        server.start();
    }

    /** The address a deployment registers the data server at. */
    URI door() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp/data");
    }

    URI other() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp/other");
    }

    /** Every request but the health checks. */
    List<Received> received() {
        return received;
    }

    void answers(Function<Received, Reply> answer) {
        this.answer = answer;
    }

    void answers(int status, String body) {
        this.answer = r -> new Reply(status, body);
    }

    void reset() {
        received.clear();
        answer = r -> new Reply(200, "{\"success\":true}");
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
