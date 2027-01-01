package com.daquv.quviagent.session;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonMcpTokens;
import com.daquv.quviagent.identity.PersonRuns;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * 가짜 quvi-data 하나를 붙인 대화 면의 시험 바탕 — 이 바탕을 잇는 시험 클래스는 Spring context 하나를 함께 쓴다(설정·빈·
 * {@code @DynamicPropertySource} 가 모두 여기 하나다). 가짜 서버는 JVM 이 끝날 때 멈춘다 — 한 클래스가 멈추면 같은 context 를 쓰는
 * 다음 클래스가 닿을 곳을 잃는다.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "test.llm.model-type=vllm",
        "test.llm.model=test-model"})
@Import(QuviDataSessionTestBase.Beans.class)
abstract class QuviDataSessionTestBase {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        IdentityVerifier testIdentityVerifier() {
            return TestPeople.verifier();
        }

        @Bean
        @Primary
        PersonRuns testPersonRuns() {
            return TestPeople.runs();
        }

        @Bean
        @Primary
        PersonMcpTokens testPersonMcpTokens() {
            return TestPeople.mcpTokens();
        }

        @Bean
        @Primary
        StubAdapter stubAdapter(SessionStore store) {
            return new StubAdapter(store);
        }
    }

    static final String ADA = "Bearer https://idp.example/realm|ada";
    static final String BOB = "Bearer https://idp.example/realm|bob";
    static final String EVE = "Bearer https://idp.example/realm|eve";
    static final FakeQuviData QUVI_DATA = FakeQuviData.start();

    @DynamicPropertySource
    static void quviDataMcp(DynamicPropertyRegistry registry) {
        registry.add("test.mcp-server.url", () -> QUVI_DATA.address().toString());
    }

    @LocalServerPort
    int port;
    @Autowired
    StubAdapter adapter;
    @Autowired
    JdbcTemplate jdbc;

    final HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void cleanStoreAndQuvi() {
        for (String table : List.of("quring_audit_log", "quring_text_store", "quring_node",
                "quring_event", "quring_session_member", "quring_generation",
                "quring_workflow", "quring_session")) {
            jdbc.update("DELETE FROM " + table);
        }
        // Ada 는 SQL 하한선(Universe Admin) 위, Bob 은 역할 없는 계정이다.
        TestPermissions.clear(jdbc);
        TestPermissions.role(jdbc, "ada", "UNIVERSE_ADMIN");
        TestPermissions.account(jdbc, "bob");
        adapter.drain();
        QUVI_DATA.calls.clear();
        QUVI_DATA.refuse = null;
        QUVI_DATA.answer = null;
        QUVI_DATA.tools = List.of();
        QUVI_DATA.listed = FakeQuviData.CATALOG;
        QUVI_DATA.prompts = null;
        QUVI_DATA.promptReads.clear();
        QUVI_DATA.rpcErrors = Map.of();
        QUVI_DATA.statuses = Map.of();
        QUVI_DATA.reads.clear();
        QUVI_DATA.resource = null;
    }

    // ===== 도우미 =====

    String sessionWithBob() throws Exception {
        String id = post("/api/sessions", ADA, "{\"clientRequestId\":\"r-" + System.nanoTime() + "\"}").body()
                .path("id").asText();
        String bob = TestPeople.idOf(BOB);
        if (post("/api/sessions/" + id + "/members", ADA,
                "{\"kind\":\"person\",\"personId\":\"" + bob + "\",\"name\":\"Bob\"}").status() != 200) {
            throw new AssertionError("Bob was not added");
        }
        return id;
    }

    String answeredBy(String id, String auth) throws Exception {
        post("/api/sessions/" + id + "/messages", auth,
                "{\"text\":\"@default sales by region\",\"clientRequestId\":\"m-" + System.nanoTime() + "\"}");
        adapter.step(3);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (System.nanoTime() < deadline) {
            List<String> done = jdbc.queryForList("SELECT workflow_id FROM quring_workflow WHERE session_id = ?"
                    + " AND workflow_type = 'AGENT' AND workflow_status <> 'running'", String.class, id);
            if (!done.isEmpty()) {
                return done.get(0);
            }
            Thread.sleep(25);
        }
        throw new AssertionError("the turn did not finish");
    }

    record Reply(int status, JsonNode body) {
    }

    Reply get(String path, String auth) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Authorization", auth)
                .GET());
    }

    Reply post(String path, String auth) throws Exception {
        return post(path, auth, "{}");
    }

    Reply post(String path, String auth, String body) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Authorization", auth)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    /** 본문이 JSON 이 아닐 수 있는 답 — 파일이면 그 바이트와 머리다. */
    record FileReply(int status, HttpResponse<byte[]> response) {

        byte[] bytes() {
            return response.body();
        }

        String header(String name) {
            return response.headers().firstValue(name).orElse(null);
        }

        JsonNode json() throws IOException {
            return JsonMappers.DEFAULT.readTree(response.body());
        }
    }

    FileReply postForFile(String path, String auth, String body) throws Exception {
        HttpResponse<byte[]> response = http.send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("Authorization", auth).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofByteArray());
        return new FileReply(response.statusCode(), response);
    }

    /** 브라우저 로그인 쿠키와 함께 — 그 로그인이 드는 것(조회 목적)을 다루는 요청이다. */
    Reply post(String path, String auth, String body, String loginCookie) throws Exception {
        return send(HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path)).header("Authorization", auth)
                .header("Cookie", AuthCookies.LOGIN + "=" + loginCookie)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)));
    }

    private Reply send(HttpRequest.Builder request) throws Exception {
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Reply(response.statusCode(),
                response.body().isBlank() ? null : JsonMappers.DEFAULT.readTree(response.body()));
    }

    /**
     * quvi-data 에 온 {@code tools/call} 하나. {@code token} 은 Authorization 에 실린 것, {@code inputResponses} 는 확인에 보낸 답(없으면
     * missing node), {@code requestState} 는 그 답이 실어 온 물음의 상태(없으면 null), {@code requestId} 는 {@code X-Request-Id}.
     */
    record Call(String token, String tool, JsonNode arguments, JsonNode inputResponses, String requestState,
                String requestId) {

        String who() {
            return token.substring(token.indexOf('|') + 1);
        }
    }

    /** quvi-data 에 온 {@code resources/read} 하나 — {@code token} 은 Authorization 에 실린 것. */
    record Read(String token, String uri) {

        String who() {
            return token.substring(token.indexOf('|') + 1);
        }
    }

    /**
     * 가짜 quvi — {@code tools/list} 는 quvi-data 가 화면에 밝히는 표시({@code _meta.ui.visibility}·{@code annotations.readOnlyHint}·
     * {@code inputSchema}·{@code outputSchema}·SQL 인자의 {@code contentMediaType})를 단 {@link #listed} 와 이름만 단 {@link #tools}
     * 다. 받은 {@code tools/call} 을 모두 적는다. {@link #refuse} 면 그 글로 거절하고, {@link #answer} 가 있으면 그것이
     * 결과(MCP {@code result} 객체)를 짓고, 없으면 {@code GetResultPage} 에 부른 사람마다 다른 행을 낸다. {@link #rpcErrors} 에
     * 이름이 든 도구는 JSON-RPC error 로 답한다.
     */
    static final class FakeQuviData {

        final HttpServer server;
        final List<Call> calls = new CopyOnWriteArrayList<>();
        volatile String refuse;
        volatile Function<Call, Map<String, Object>> answer;
        /** {@code tools/list} 가 {@link #listed} 뒤에 더 내는 도구의 이름 — 표시 없이(모델만 본다). 기본은 없다. */
        volatile List<String> tools = List.of();
        /** {@code tools/list} 가 내는 도구 정의 그대로 — 기본은 {@link #CATALOG}. */
        volatile List<Map<String, Object>> listed = CATALOG;
        /** Bearer 토큰 → {@code prompts/list} 의 result({@code error} 하나를 든 맵이면 그 JSON-RPC error). 없으면 prompt 가 없다. */
        volatile Function<String, Map<String, Object>> prompts;
        /** {@code prompts/list} 를 부른 토큰 — 부른 차례대로. */
        final List<String> promptReads = new CopyOnWriteArrayList<>();
        /** 도구 이름 → 그 도구의 {@code tools/call} 에 JSON-RPC error 로 답할 {@code error} 객체. */
        volatile Map<String, Map<String, Object>> rpcErrors = Map.of();
        /** JSON-RPC method → 그 method 에 본문 없이 답할 HTTP status. */
        volatile Map<String, Integer> statuses = Map.of();
        final List<Read> reads = new CopyOnWriteArrayList<>();
        /**
         * {@code resources/read} 의 답 — {@code contents} 를 든 결과이거나, {@code error} 하나를 든 맵이면 그 JSON-RPC error. 없으면
         * 모르는 자원(-32002)이다.
         */
        volatile Function<Read, Map<String, Object>> resource;

        private FakeQuviData(HttpServer server) {
            this.server = server;
        }

        static FakeQuviData start() {
            try {
                HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
                FakeQuviData fake = new FakeQuviData(server);
                server.createContext("/mcp", fake::handle);
                server.start();
                Runtime.getRuntime().addShutdownHook(new Thread(() -> server.stop(0)));
                return fake;
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        URI address() {
            return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp");
        }

        static Map<String, Object> text(String text) {
            return Map.of("content", List.of(Map.of("type", "text", "text", text)));
        }

        static Map<String, Object> json(Object value) {
            try {
                return text(JsonMappers.DEFAULT.writeValueAsString(value));
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
        }

        static Map<String, Object> error(String text) {
            return Map.of("isError", true, "content", List.of(Map.of("type", "text", "text", text)));
        }

        private static final List<String> APP = List.of("app");
        private static final List<String> MODEL_AND_APP = List.of("model", "app");

        /** 조회 목적의 두 도구 — 이름은 quvi-data 의 것과 다르다. agent 는 이름이 아니라 {@code _meta} 의 자리로 찾는다. */
        static final String PURPOSE_POLICY = "ReadPurposeSettings";
        static final String PURPOSE_CHOICE = "RecordPurposeChoice";
        private static final String ROLE_POLICY = "inquiry-purpose-policy";
        private static final String ROLE_CHOICE = "inquiry-purpose-choice";

        /**
         * quvi-data 의 {@code /mcp/data} 가 밝히는 도구 가운데 화면이 쓰는 것 — 이름·인자·표시는 quvi-data 의 정의를 흉내 낸다. agent 는
         * 이 표시만 읽고 이름은 읽지 않는다.
         */
        static final List<Map<String, Object>> CATALOG = List.of(
                tool("ListTables", MODEL_AND_APP, true, object(Map.of("area", string(), "view", string(),
                        "id", string()), List.of()), null),
                tool("GetTableSchema", MODEL_AND_APP, true, object(Map.of("tables", Map.of("type", "array",
                        "minItems", 1, "items", string())), List.of("tables")), null),
                tool("RetrieveCodeMapping", MODEL_AND_APP, true, object(Map.of("columnHint", string(),
                        "query", string(), "topK", count(1), "codeValues", Map.of("type", "array",
                                "items", string())), List.of()), null),
                tool("ExecuteSql", MODEL_AND_APP, false, object(Map.of("sql", sql(), "cursor", string(),
                        "resultIndex", count(0), "offset", count(0), "load", Map.of("type", "boolean")), List.of()),
                        null),
                tool("GetResultPage", MODEL_AND_APP, true, object(Map.of("workflowId", string(), "index", count(0),
                        "offset", count(0), "limit", count(1)), List.of("workflowId", "index")),
                        object(Map.of("workflowId", string(), "index", count(0), "offset", count(0),
                                "rowCount", Map.of("type", "integer"), "hasMore", Map.of("type", "boolean"),
                                "columns", Map.of("type", "array"), "rows", Map.of("type", "array")), List.of())),
                tool("ShapedSql", APP, true, object(Map.of("sql", sql()), List.of("sql")), null),
                tool("ColumnStats", APP, true, object(Map.of("table", string(), "column", string()),
                        List.of("table", "column")), null),
                tool("TablePreview", APP, true, preview(Map.of("limit", count(1), "offset", count(0))), null),
                tool("ListSavedSql", APP, true, object(Map.of(), List.of()), null),
                tool("SaveSql", APP, false, object(Map.of("title", string(), "sql", sql(), "workflowId", string(),
                        "index", count(0), "sqlEdited", Map.of("type", "boolean")), List.of("title", "sql")), null),
                tool("DeleteSavedSql", APP, false, object(Map.of("id", count(1)), List.of("id")), null),
                tool("ExportQuery", APP, true, object(Map.of("sql", sql(), "format", format()), List.of("sql")),
                        null),
                tool("ExportAnswerItem", APP, true, object(Map.of("workflowId", string(), "index", count(0),
                        "format", format()), List.of("workflowId", "index")), null),
                tool(PURPOSE_POLICY, APP, true, object(Map.of(), List.of()), null, ROLE_POLICY),
                tool(PURPOSE_CHOICE, APP, false, object(Map.of("code", string(), "reason", string()),
                        List.of("code")), null, ROLE_CHOICE),
                tool("ListUndeclaredInquiries", APP, true, object(Map.of("page", count(0), "size", count(1)),
                        List.of()), null),
                tool("DeclareInquiryPurpose", APP, false, object(Map.of("code", string(), "reason", string(),
                        "keys", Map.of("type", "array", "minItems", 1, "maxItems", 500, "items", string())),
                        List.of("code", "keys")), null),
                tool("GetReleaseForResult", APP, true, object(Map.of("workflowId", string(), "index", count(0)),
                        List.of("workflowId", "index")), null),
                tool("RequestRelease", APP, false, object(Map.of("workflowId", string(), "index", count(0),
                        "reason", string(), "days", Map.of("type", "integer", "minimum", 1, "maximum", 365)),
                        List.of("workflowId", "index", "reason", "days")), null));

        /** @param visibility null 이면 표시하지 않는다(모델만 본다) */
        static Map<String, Object> tool(String name, List<String> visibility, boolean readOnly,
                                        Map<String, Object> inputSchema, Map<String, Object> outputSchema) {
            return tool(name, visibility, readOnly, inputSchema, outputSchema, null);
        }

        /** @param role {@code _meta["com.daquv.quvi/role"]} — null 이면 싣지 않는다 */
        static Map<String, Object> tool(String name, List<String> visibility, boolean readOnly,
                                        Map<String, Object> inputSchema, Map<String, Object> outputSchema,
                                        String role) {
            Map<String, Object> def = new LinkedHashMap<>();
            def.put("name", name);
            def.put("description", "");
            def.put("inputSchema", inputSchema);
            def.put("annotations", Map.of("readOnlyHint", readOnly, "openWorldHint", false));
            if (outputSchema != null) {
                def.put("outputSchema", outputSchema);
            }
            Map<String, Object> meta = new LinkedHashMap<>();
            if (visibility != null) {
                meta.put("ui", Map.of("visibility", visibility));
            }
            if (role != null) {
                meta.put("com.daquv.quvi/role", role);
            }
            if (!meta.isEmpty()) {
                def.put("_meta", meta);
            }
            return def;
        }

        static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
            return Map.of("type", "object", "properties", properties, "required", required,
                    "additionalProperties", false);
        }

        static Map<String, Object> string() {
            return Map.of("type", "string");
        }

        static Map<String, Object> sql() {
            return Map.of("type", "string", "contentMediaType", "application/sql");
        }

        static Map<String, Object> count(int minimum) {
            return Map.of("type", "integer", "minimum", minimum);
        }

        private static Map<String, Object> format() {
            return Map.of("type", "string", "enum", List.of("csv", "xlsx"));
        }

        // 미리보기와 그 내보내기가 같이 받는 테이블·정렬·필터.
        private static Map<String, Object> preview(Map<String, Object> more) {
            Map<String, Object> properties = new LinkedHashMap<>(more);
            properties.put("table", string());
            properties.put("sort", Map.of("type", "object", "properties", Map.of("column", string(),
                    "direction", Map.of("type", "string", "enum", List.of("asc", "desc"))),
                    "required", List.of("column"), "additionalProperties", false));
            properties.put("filters", Map.of("type", "array", "items", Map.of("type", "object",
                    "properties", Map.of("column", string(), "values", Map.of("type", "array", "items", string()),
                            "includeNull", Map.of("type", "boolean")),
                    "required", List.of("column"), "additionalProperties", false)));
            return object(properties, List.of("table"));
        }

        private void handle(HttpExchange ex) throws IOException {
            JsonNode req = JsonMappers.DEFAULT.readTree(ex.getRequestBody());
            JsonNode id = req.get("id");
            if (id == null) {
                ex.sendResponseHeaders(202, -1);
                ex.close();
                return;
            }
            Object result;
            Map<String, Object> rpcError = null;
            if ("tools/call".equals(req.path("method").asText())) {
                String token = ex.getRequestHeaders().getFirst("Authorization").substring("Bearer ".length());
                JsonNode params = req.path("params");
                Call call = new Call(token, params.path("name").asText(), params.path("arguments"),
                        params.path("inputResponses"), params.path("requestState").asText(null),
                        ex.getRequestHeaders().getFirst("X-Request-Id"));
                calls.add(call);
                Function<Call, Map<String, Object>> custom = answer;
                rpcError = rpcErrors.get(call.tool());
                result = refuse != null ? error(refuse) : custom != null ? custom.apply(call) : page(call);
            } else if ("resources/read".equals(req.path("method").asText())) {
                Read read = new Read(ex.getRequestHeaders().getFirst("Authorization").substring("Bearer ".length()),
                        req.path("params").path("uri").asText());
                reads.add(read);
                Function<Read, Map<String, Object>> custom = resource;
                Map<String, Object> answered = custom == null ? null : custom.apply(read);
                if (answered == null) {
                    rpcError = Map.of("code", -32002, "message", "Resource not found: " + read.uri());
                    result = Map.of();
                } else if (answered.get("error") instanceof Map<?, ?> error) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typed = (Map<String, Object>) error;
                    rpcError = typed;
                    result = Map.of();
                } else {
                    result = answered;
                }
            } else if ("tools/list".equals(req.path("method").asText())) {
                List<Map<String, Object>> all = new ArrayList<>(listed);
                tools.forEach(name -> all.add(Map.of("name", name, "description", "",
                        "inputSchema", Map.of("type", "object"))));
                result = Map.of("tools", all);
            } else if ("prompts/list".equals(req.path("method").asText())) {
                String token = ex.getRequestHeaders().getFirst("Authorization").substring("Bearer ".length());
                promptReads.add(token);
                Function<String, Map<String, Object>> custom = prompts;
                Map<String, Object> answered = custom == null ? Map.of("prompts", List.of()) : custom.apply(token);
                if (answered.get("error") instanceof Map<?, ?> error) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> typed = (Map<String, Object>) error;
                    rpcError = typed;
                    result = Map.of();
                } else {
                    result = answered;
                }
            } else {
                result = Map.of("protocolVersion", "2025-06-18", "capabilities", Map.of("tools", Map.of(),
                                "prompts", Map.of()),
                        "serverInfo", Map.of("name", "fake-quvi", "version", "0"));
            }
            Integer status = statuses.get(req.path("method").asText());
            if (status != null) {
                ex.sendResponseHeaders(status, -1);
                ex.close();
                return;
            }
            byte[] body = JsonMappers.DEFAULT.writeValueAsBytes(rpcError != null
                    ? Map.of("jsonrpc", "2.0", "id", id, "error", rpcError)
                    : Map.of("jsonrpc", "2.0", "id", id, "result", result));
            ex.getResponseHeaders().add("Content-Type", "application/json");
            ex.sendResponseHeaders(200, body.length);
            try (OutputStream out = ex.getResponseBody()) {
                out.write(body);
            }
        }

        private static Map<String, Object> page(Call call) {
            if (!"GetResultPage".equals(call.tool())) {
                return error("tool '" + call.tool() + "' is not on this fake");
            }
            return json(Map.of("workflowId", call.arguments().path("workflowId").asText(), "index", 0, "offset", 0,
                    "rowCount", 1, "hasMore", false,
                    "columns", List.of(Map.of("name", "region"), Map.of("name", "sales")),
                    "rows", List.of(List.of("rows for " + call.who(), 1))));
        }
    }
}
