package com.daquv.quviagent.trigger;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * 시험의 MCP 서버 — 토큰의 사람마다 자기 item 의 목록이 있고, 자원 {@value #RESOURCE} 와 조회 도구 {@code ListItems} 가 그것을 낸다.
 * 구독을 어느 revision 으로 내놓는지, 아예 내놓지 않는지를 {@link Speaks} 가 정한다.
 */
final class TestSourceServer implements AutoCloseable {

    static final String RESOURCE = "test://items";

    enum Speaks {
        /** 2026-07-28 — {@code subscriptions/listen} 의 응답 스트림. */
        LISTEN,
        /** 2025-06-18 — GET 스트림과 {@code resources/subscribe}. 앞의 revision 은 모른다. */
        SESSION,
        /** 구독이 없다 — 조회 도구뿐이다. */
        TOOL_ONLY
    }

    private record Listener(String person, HttpExchange exchange, String listenId) {
    }

    private final Speaks speaks;
    private final HttpServer http;
    private final ExecutorService threads = Executors.newCachedThreadPool(r -> {
        Thread t = new Thread(r, "test-source-server");
        t.setDaemon(true);
        return t;
    });
    private final Map<String, List<ObjectNode>> items = new ConcurrentHashMap<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    final AtomicInteger reads = new AtomicInteger();
    /** 마지막 조회 호출이 실은 인자. */
    volatile JsonNode lastArguments;
    /** 읽기가 이 글로 실패한다. */
    volatile String failing;
    /** 그 사람의 조회 호출이 답하기까지 걸리는 시간. */
    final Map<String, Duration> slow = new ConcurrentHashMap<>();
    /** 구독을 받아들이되 이 자원은 듣지 않는다고 답한다. */
    volatile boolean honoursNothing;

    TestSourceServer(Speaks speaks) throws IOException {
        this.speaks = speaks;
        this.http = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        http.setExecutor(threads);
        http.createContext("/mcp", exchange -> {
            try {
                handle(exchange);
            } catch (RuntimeException e) {
                exchange.close();
                throw e;
            }
        });
        http.start();
    }

    URI url() {
        return URI.create("http://127.0.0.1:" + http.getAddress().getPort() + "/mcp");
    }

    /** item 하나를 그 사람에게 더하고, 그 사람의 구독에 알린다. */
    void add(String person, String json) {
        try {
            items.computeIfAbsent(person, p -> new CopyOnWriteArrayList<>())
                    .add((ObjectNode) JsonMappers.DEFAULT.readTree(json));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        for (Listener l : listeners) {
            if (l.person().equals(person)) {
                push(l, Map.of("jsonrpc", "2.0", "method", "notifications/resources/updated", "params",
                        Map.of("uri", RESOURCE)));
            }
        }
    }

    int listening() {
        return listeners.size();
    }

    /** 서버가 구독을 끝낸다. */
    void endStreams() {
        for (Listener l : listeners) {
            if (l.listenId() != null) {
                push(l, Map.of("jsonrpc", "2.0", "id", l.listenId(), "result", Map.of()));
            }
            listeners.remove(l);
            l.exchange().close();
        }
    }

    @Override
    public void close() {
        http.stop(0);
        threads.shutdownNow();
    }

    private void handle(HttpExchange ex) throws IOException {
        String authorization = String.valueOf(ex.getRequestHeaders().getFirst("Authorization"));
        String person = authorization.substring(authorization.indexOf(TestPeople.MINTED) + TestPeople.MINTED.length());
        if ("GET".equals(ex.getRequestMethod())) {
            if (speaks == Speaks.SESSION) {
                stream(ex, new Listener(person, ex, null));
            } else {
                send(ex, 405, "text/plain", "");
            }
            return;
        }
        JsonNode request = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        boolean stateless = "2026-07-28".equals(ex.getRequestHeaders().getFirst("MCP-Protocol-Version"));
        if (stateless && speaks == Speaks.SESSION) {
            send(ex, 400, "text/plain", "unsupported protocol version");
            return;
        }
        if (!request.has("id")) {
            send(ex, 202, "text/plain", "");
            return;
        }
        String method = request.path("method").asText();
        JsonNode params = request.path("params");
        if ("subscriptions/listen".equals(method) && speaks == Speaks.LISTEN) {
            Listener l = new Listener(person, ex, request.path("id").asText());
            stream(ex, l);
            push(l, Map.of("jsonrpc", "2.0", "method", "notifications/subscriptions/acknowledged", "params",
                    Map.of("notifications", honoursNothing ? Map.of() : params.path("notifications"))));
            return;
        }
        Object result = switch (method) {
            case "initialize" -> {
                ex.getResponseHeaders().add("Mcp-Session-Id", "s-" + person);
                yield Map.of("protocolVersion", "2025-06-18", "capabilities", capabilities(),
                        "serverInfo", Map.of("name", "test"));
            }
            case "server/discover" -> Map.of("capabilities", capabilities(), "serverInfo", Map.of("name", "test"));
            case "tools/list" -> Map.of("tools", List.of(tool("ListItems", true), tool("CloseItem", false)));
            case "resources/subscribe" -> Map.of();
            case "resources/read" -> failing != null ? null : Map.of("contents", List.of(Map.of("uri", RESOURCE,
                    "mimeType", "application/json", "text", body(person, null).toString())));
            case "tools/call" -> called(person, params.path("arguments"));
            default -> null;
        };
        Map<String, Object> answer = new LinkedHashMap<>(Map.of("jsonrpc", "2.0", "id", request.get("id")));
        if (result == null) {
            answer.put("error", Map.of("code", -32000, "message", failing == null ? "unknown method" : failing));
        } else {
            answer.put("result", result);
        }
        send(ex, 200, "application/json", JsonMappers.DEFAULT.writeValueAsString(answer));
    }

    private Object capabilities() {
        return speaks == Speaks.TOOL_ONLY ? Map.of("tools", Map.of())
                : Map.of("tools", Map.of(), "resources", Map.of("subscribe", true));
    }

    private static Object tool(String name, boolean readOnly) {
        return Map.of("name", name, "description", name, "inputSchema", Map.of("type", "object"), "annotations",
                Map.of("readOnlyHint", readOnly));
    }

    private Object called(String person, JsonNode arguments) {
        lastArguments = arguments;
        try {
            Thread.sleep(slow.getOrDefault(person, Duration.ZERO).toMillis());
        } catch (InterruptedException closing) {
            Thread.currentThread().interrupt();
        }
        if (failing != null) {
            return Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", failing)));
        }
        ObjectNode body = body(person, arguments.get("after"));
        return Map.of("content", List.of(Map.of("type", "text", "text", body.toString())), "structuredContent", body);
    }

    private ObjectNode body(String person, JsonNode after) {
        reads.incrementAndGet();
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        var list = body.putArray("items");
        for (ObjectNode item : items.getOrDefault(person, List.of())) {
            if (after == null || item.path("id").asLong() >= after.asLong()) {
                list.add(item);
            }
        }
        return body;
    }

    private void stream(HttpExchange ex, Listener listener) throws IOException {
        ex.getResponseHeaders().add("Content-Type", "text/event-stream");
        ex.sendResponseHeaders(200, 0);
        ex.getResponseBody().write(": open\n\n".getBytes(StandardCharsets.UTF_8));
        ex.getResponseBody().flush();
        listeners.add(listener);
    }

    private void push(Listener l, Object message) {
        try {
            OutputStream out = l.exchange().getResponseBody();
            synchronized (l) {
                out.write(("event: message\ndata: " + JsonMappers.DEFAULT.writeValueAsString(message) + "\n\n")
                        .getBytes(StandardCharsets.UTF_8));
                out.flush();
            }
        } catch (IOException gone) {
            listeners.remove(l);
        }
    }

    private static void send(HttpExchange ex, int status, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", type);
        ex.sendResponseHeaders(status, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            ex.getResponseBody().write(bytes);
        }
        ex.close();
    }
}
