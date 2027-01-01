package com.daquv.quviagent.adapter.nativeloop;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * 가짜 MCP 서버(streamable-HTTP). 도구 셋: {@code lookup}(글 결과), {@code slow}(풀어 줄 때까지 멈춤), {@code odd}(모르는 content
 * 블록 종류를 낸다). {@code lookup} 의 응답은 SSE 로, 앞에 모르는 알림 이벤트를 끼워 보낸다. {@code write_rows} 는 실제 quvi 처럼
 * 첫 호출에 {@code input_required}(form elicitation + requestState)로 사람의 확인을 요구하고, 승인한 답이 실린 재시도에서만
 * 쓴다 — 쓴 것은 {@link #writes}, 거절 통지는 {@link #declines} 에 쌓인다. {@code big} 은 {@link #bigSize} 글자를 낸다.
 * {@link #PAGE}·{@link #ROWS}·{@link #LIST} 는 이름이 아니라 schema 의 모양으로 결과 쪽·endpoint 행·endpoint 목록 도구임을 밝힌다
 * — 이름은 일부러 quvi-data 의 것이 아니다. {@link #CARD} 는 결과를 그리는 MCP Apps 자원({@code _meta.ui.resourceUri})을 밝힌다.
 *
 * <p>Semantic Context: 기본은 아무것도 광고하지 않는다({@code server/discover} 는 JSON-RPC {@code -32601}). {@link #serveSemanticContextFixtures}
 * 를 부르면 {@code server/discover}·{@code skills/list}·{@code resources/read} 를 {@code contracts/fixtures/mcp-skills/} 의
 * 파일 글자 그대로 낸다 — 실제 quvi-data 의 응답과 같다는 것은 quvi-data 쪽 {@code McpSkillsWireFixtureTest} 가 맡는다.
 */
final class FakeMcpServer implements AutoCloseable {

    static final String PAGE = "PeekRows";
    static final String ROWS = "EndpointRows";
    static final String LIST = "EndpointList";
    static final String CARD = "TellFigures";
    /** 결과로 {@code resource_link} 하나({@link #HANDOFF_URI})를 내는 도구. */
    static final String HANDOFF = "handoff";
    /** base64 로 밝힌 {@code content} 칸을 받는 도구 — 받은 인자는 {@link #calls} 에 쌓인다. */
    static final String ACCEPT_FILE = "accept_file";
    /** 글과 그림({@link #shots})을 함께 내는 도구. */
    static final String SHOT = "screenshot";
    static final String HANDOFF_URI = "fake://file/1";

    record Call(String tool, Map<String, Object> arguments, String authorization) {
    }

    private final HttpServer server;
    final List<Call> calls = new CopyOnWriteArrayList<>();
    final List<String> authorizations = new CopyOnWriteArrayList<>();
    final CountDownLatch slowStarted = new CountDownLatch(1);
    final CountDownLatch slowRelease = new CountDownLatch(1);
    /** {@code slow} 에 들어와 있는(풀려나지 않은 것까지 합친) 호출 수. */
    final AtomicInteger slowEntered = new AtomicInteger();
    volatile List<String> advertised = List.of("lookup", "slow", "odd");
    /** 0 이 아니면 {@code tools/list} 를 이 HTTP status 와 {@link #REFUSAL_BODY} 로 거절한다. */
    volatile int toolsListStatus = 0;
    static final String REFUSAL_BODY = "{\"error\":\"invalid_token\",\"detail\":\"token tok-secret-123 expired\"}";
    /** 승인한 답으로 실제로 쓴 호출의 인자. */
    final List<Map<String, Object>> writes = new CopyOnWriteArrayList<>();
    final List<String> declines = new CopyOnWriteArrayList<>();
    /** tools/call 요청의 {@code params._meta} — 클라이언트가 revision·capability 를 밝혔는지 본다. */
    final List<JsonNode> callMetas = new CopyOnWriteArrayList<>();
    /** tools/call 요청의 {@code X-Request-Id}. */
    final List<String> callRequestIds = new CopyOnWriteArrayList<>();
    final List<String> usedStates = new CopyOnWriteArrayList<>();
    volatile String elicitMessage = "Insert 3 rows into orders\nAffects table: orders";
    /** 물음이 함께 낸 화면의 주소({@code _meta.ui.resourceUri}). null 이면 내지 않는다. */
    volatile String elicitScreen;
    /** 그 화면이 서 있는 동안 물음의 글 대신 보일 글. null 이면 내지 않는다. */
    volatile String elicitBesideScreen;
    /** {@code write_rows} 가 묻는 form 의 {@code requestedSchema}. */
    volatile Map<String, Object> elicitSchema = Map.of("type", "object", "properties",
            Map.of("choice", Map.of("type", "string", "enum", List.of("approve", "decline"))),
            "required", List.of("choice"));
    /** null 이 아니면 {@code write_rows} 가 form 대신 이 링크로 묻는다 — 사람은 그 페이지에서 정한다. */
    volatile String askUrl;
    /** 그 페이지에서 정해진 끝. null 이면 아직 정하지 않아 수락에도 같은 링크로 다시 묻는다. */
    volatile String pageOutcome;
    /** 수락한 답의 {@code content} — 승인이 무엇을 보냈는지 본다. */
    final List<JsonNode> acceptedContents = new CopyOnWriteArrayList<>();
    volatile int bigSize = 0;
    volatile List<byte[]> shots = List.of();
    /** {@link #PAGE} 가 글로 내는 한 쪽. */
    volatile Map<String, Object> resultPage = Map.of();
    /** {@link #ROWS} 가 글로 내는 payload. */
    volatile Map<String, Object> endpointRows = Map.of();
    /** null 이 아니면 {@link #PAGE} 를 이 {@code structuredContent.errorCode} 를 단 도구 오류로 거절한다. */
    volatile String resultPageRefusal;
    /** 이 값이 null 이 아니면 {@code server/discover} 가 이 글을 {@code result} 로 그대로 낸다. */
    volatile String discoverResult;
    /** {@code initialize} 결과의 {@code instructions}(session revision). null 이면 싣지 않는다. */
    volatile String initializeInstructions;
    volatile String skillsListResult;
    /** uri → {@code resources/read} 의 {@code result}. 없는 uri 는 -32602. */
    final java.util.Map<String, String> resourceResults = new java.util.concurrent.ConcurrentHashMap<>();
    /** 받은 method 를 순서대로. */
    final List<String> methods = new CopyOnWriteArrayList<>();
    /** {@code resources/read} 요청의 {@code Mcp-Name} 헤더. */
    final List<String> resourceReadNames = new CopyOnWriteArrayList<>();
    private final AtomicInteger stateSeq = new AtomicInteger();

    FakeMcpServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", this::handle);
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "fake-mcp");
            t.setDaemon(true);
            return t;
        }));
        server.start();
    }

    URI address() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
    }

    private void handle(HttpExchange ex) throws IOException {
        String auth = ex.getRequestHeaders().getFirst("Authorization");
        authorizations.add(auth);
        JsonNode req = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
        String method = req.path("method").asText();
        if (req.get("id") != null) {
            methods.add(method);
        }
        JsonNode id = req.get("id");
        if (id == null) {
            ex.sendResponseHeaders(202, -1);
            ex.close();
            return;
        }
        switch (method) {
            case "initialize" -> {
                ex.getResponseHeaders().add("Mcp-Session-Id", "s-1");
                Map<String, Object> result = new LinkedHashMap<>(Map.of("protocolVersion", "2025-06-18",
                        "capabilities", Map.of("tools", Map.of()), "serverInfo", Map.of("name", "fake", "version", "0")));
                if (initializeInstructions != null) {
                    result.put("instructions", initializeInstructions);
                }
                json(ex, id, result);
            }
            case "tools/list" -> {
                if (toolsListStatus != 0) {
                    byte[] body = REFUSAL_BODY.getBytes(StandardCharsets.UTF_8);
                    ex.sendResponseHeaders(toolsListStatus, body.length);
                    try (OutputStream out = ex.getResponseBody()) {
                        out.write(body);
                    }
                } else {
                    json(ex, id, Map.of("tools", advertised.stream().map(this::spec).toList()));
                }
            }
            case "tools/call" -> call(ex, id, req.path("params"), auth);
            case "server/discover" -> {
                if (discoverResult == null) {
                    errorEnvelope(ex, id, -32601, "Method not found");
                } else {
                    raw(ex, id, discoverResult);
                }
            }
            case "skills/list" -> raw(ex, id, skillsListResult == null ? "{\"skills\":[]}" : skillsListResult);
            case "resources/read" -> {
                resourceReadNames.add(ex.getRequestHeaders().getFirst("Mcp-Name"));
                String uri = req.path("params").path("uri").asText();
                String result = resourceResults.get(uri);
                if (result == null) {
                    errorEnvelope(ex, id, -32602, "unknown resource: " + uri);
                } else {
                    raw(ex, id, result);
                }
            }
            default -> errorEnvelope(ex, id, -32601, "Method not found: " + method);
        }
    }

    /** 세 응답을 고정 파일의 글자 그대로 낸다 — {@code skill://monthly-close/SKILL.md} 만 읽힌다. */
    FakeMcpServer serveSemanticContextFixtures() throws IOException {
        Path dir = Path.of("..", "contracts", "fixtures", "mcp-skills");
        discoverResult = Files.readString(dir.resolve("server-discover.json")).strip();
        skillsListResult = Files.readString(dir.resolve("skills-list.json")).strip();
        resourceResults.put("skill://monthly-close/SKILL.md", Files.readString(dir.resolve("resources-read.json")).strip());
        return this;
    }

    private Map<String, Object> spec(String name) {
        return switch (name) {
            case PAGE -> shaped(name, props("workflowId", "index", "offset", "limit"),
                    props("workflowId", "index", "columns", "rows", "hasMore"));
            case ROWS -> shaped(name, props("endpointId", "limit"), props("endpointId", "columns", "rows", "truncated"));
            case LIST -> shaped(name, props(), props("endpoints"));
            case CARD -> Map.of("name", name, "description", "fake tool " + name, "inputSchema", props("q"),
                    "_meta", Map.of("ui", Map.of("resourceUri", "ui://fake/card.html")));
            case ACCEPT_FILE -> Map.of("name", name, "description", "fake tool " + name, "inputSchema",
                    Map.of("type", "object", "properties", Map.of("content",
                            Map.of("type", "string", "contentEncoding", "base64", "description", "The file."))));
            default -> Map.of("name", name, "description", "fake tool " + name,
                    "inputSchema", Map.of("type", "object", "properties", Map.of("q", Map.of("type", "string"))));
        };
    }

    private static Map<String, Object> shaped(String name, Map<String, Object> input, Map<String, Object> output) {
        return Map.of("name", name, "description", "fake tool " + name, "inputSchema", input, "outputSchema", output);
    }

    private static Map<String, Object> props(String... names) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (String n : names) {
            properties.put(n, Map.of());
        }
        return Map.of("type", "object", "properties", properties);
    }

    @SuppressWarnings("unchecked")
    private void call(HttpExchange ex, JsonNode id, JsonNode params, String auth) throws IOException {
        String tool = params.path("name").asText();
        Map<String, Object> args = JsonMappers.DEFAULT.convertValue(params.path("arguments"), Map.class);
        calls.add(new Call(tool, args, auth));
        callMetas.add(params.path("_meta"));
        callRequestIds.add(ex.getRequestHeaders().getFirst("X-Request-Id"));
        switch (tool) {
            case "write_rows" -> writeRows(ex, id, params, args);
            case PAGE -> json(ex, id, resultPageRefusal != null
                    ? Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", "Choose an inquiry purpose first.")),
                            "structuredContent", Map.of("errorCode", resultPageRefusal))
                    : Map.of("content", List.of(Map.of("type", "text", "text",
                            JsonMappers.DEFAULT.writeValueAsString(resultPage)))));
            case ROWS -> json(ex, id, Map.of("content", List.of(Map.of("type", "text", "text",
                    JsonMappers.DEFAULT.writeValueAsString(endpointRows)))));
            case LIST -> json(ex, id, Map.of("content", List.of(Map.of("type", "text", "text",
                    "{\"endpoints\":[]}"))));
            case HANDOFF -> json(ex, id, Map.of("content", List.of(Map.of("type", "resource_link", "uri", HANDOFF_URI,
                    "name", "made.csv", "mimeType", "text/csv"))));
            case ACCEPT_FILE -> json(ex, id, Map.of("content", List.of(Map.of("type", "text", "text", "got it"))));
            case "big" -> json(ex, id, Map.of("content", List.of(Map.of("type", "text", "text",
                    "x".repeat(bigSize)))));
            case "lookup" -> sse(ex, id, Map.of("content", List.of(Map.of("type", "text", "text",
                    "result for " + args.get("q")))));
            case "slow" -> {
                slowEntered.incrementAndGet();
                slowStarted.countDown();
                try {
                    slowRelease.await(30, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                json(ex, id, Map.of("content", List.of(Map.of("type", "text", "text", "slow done"))));
            }
            case "odd" -> json(ex, id, Map.of("content", List.of(
                    Map.of("type", "hologram", "data", "AAAA", "mimeType", "x/y"),
                    Map.of("type", "text", "text", "after the odd block"))));
            case SHOT -> {
                List<Map<String, Object>> content = new ArrayList<>(List.of(Map.of("type", "text", "text", "the screen")));
                shots.forEach(b -> content.add(Map.of("type", "image", "mimeType", "image/png",
                        "data", Base64.getEncoder().encodeToString(b))));
                json(ex, id, Map.of("content", content));
            }
            default -> json(ex, id, Map.of("isError", true,
                    "content", List.of(Map.of("type", "text", "text", "unknown tool " + tool))));
        }
    }

    private void writeRows(HttpExchange ex, JsonNode id, JsonNode params, Map<String, Object> args)
            throws IOException {
        String state = params.path("requestState").asText(null);
        boolean accepted = "accept".equals(params.path("inputResponses").path("decision").path("action").asText());
        if (askUrl != null && (state == null || accepted && pageOutcome == null)) {
            json(ex, id, Map.of("resultType", "input_required", "inputRequests", Map.of("decision",
                    Map.of("method", "elicitation/create", "params",
                            Map.of("mode", "url", "message", elicitMessage, "url", askUrl, "elicitationId", "e1"))),
                    "requestState", state == null ? "qd1.s" + stateSeq.incrementAndGet() : state));
            return;
        }
        if (askUrl != null && accepted) {
            json(ex, id, Map.of("content", List.of(Map.of("type", "text", "text", pageOutcome))));
            return;
        }
        if (state == null) {
            Map<String, Object> asked = new LinkedHashMap<>(
                    Map.of("mode", "form", "message", elicitMessage, "requestedSchema", elicitSchema));
            if (elicitScreen != null) {
                Map<String, Object> meta = new LinkedHashMap<>(Map.of("ui", Map.of("resourceUri", elicitScreen)));
                if (elicitBesideScreen != null) {
                    meta.put("com.daquv.quring/message-with-view", elicitBesideScreen);
                }
                asked.put("_meta", meta);
            }
            Map<String, Object> request = Map.of("method", "elicitation/create", "params", asked);
            json(ex, id, Map.of("resultType", "input_required", "inputRequests", Map.of("decision", request),
                    "requestState", "qd1.s" + stateSeq.incrementAndGet()));
            return;
        }
        JsonNode answer = params.path("inputResponses").path("decision");
        if (!"accept".equals(answer.path("action").asText())) {
            declines.add(state);
            json(ex, id, Map.of("content", List.of(Map.of("type", "text", "text",
                    "The person did not decide (decline). Nothing was written."))));
            return;
        }
        if (usedStates.contains(state)) {
            json(ex, id, Map.of("isError", true, "content", List.of(Map.of("type", "text", "text",
                    "This requestState was already answered"))));
            return;
        }
        usedStates.add(state);
        acceptedContents.add(answer.path("content"));
        writes.add(args);
        json(ex, id, Map.of("content", List.of(Map.of("type", "text", "text", "wrote 3 rows"))));
    }

    // result 를 다시 직렬화하지 않고 받은 글자 그대로 envelope 에 넣는다.
    private void raw(HttpExchange ex, JsonNode id, String resultJson) throws IOException {
        byte[] body = ("{\"jsonrpc\":\"2.0\",\"id\":" + id + ",\"result\":" + resultJson + "}")
                .getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private void errorEnvelope(HttpExchange ex, JsonNode id, int code, String message) throws IOException {
        byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", id,
                "error", Map.of("code", code, "message", message)));
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private void json(HttpExchange ex, JsonNode id, Object result) throws IOException {
        byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(Map.of("jsonrpc", "2.0", "id", id, "result", result));
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private void sse(HttpExchange ex, JsonNode id, Object result) throws IOException {
        String unknown = JsonMappers.DEFAULT.writeValueAsString(
                Map.of("jsonrpc", "2.0", "method", "notifications/something_new", "params", Map.of()));
        String response = JsonMappers.DEFAULT.writeValueAsString(
                Map.of("jsonrpc", "2.0", "id", id, "result", result));
        byte[] body = ("event: message\ndata: " + unknown + "\n\nevent: message\ndata: " + response + "\n\n")
                .getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "text/event-stream");
        ex.sendResponseHeaders(200, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    @Override
    public void close() {
        slowRelease.countDown();
        server.stop(0);
    }
}
