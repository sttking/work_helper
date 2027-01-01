package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — a tool the screen calls is called as the person who is looking, never for a model: quvi gets that
 * person's own freshly minted token and only the arguments the tool's inputSchema declares, the call lands in the Audit
 * Log under that person, and nothing of the answer is kept. Which tools the screen may call is what the data server marks
 * on the tool ({@code _meta.ui.visibility} with {@code app}), never its name: a tool it does not mark for the app, an
 * argument its schema does not declare or a value its schema does not take, a person outside the session and a Workflow
 * the caller cannot see never reach quvi-data, and a tool not marked read-only puts quvi-data's question to the caller.
 * A refusal of quvi passes as written, an unreachable quvi-data is a bad gateway, and a quvi that does not know the tool
 * (the gate is off there) is a tool that is not there.
 */
class ScreenToolRelayTest extends QuviDataSessionTestBase {

    private static final String SQL = "SELECT region, SUM(amount) FROM orders GROUP BY region";

    // quvi-data 의 실제 모양 — 성공 봉투 안의 data. 값에 부른 사람을 넣어 누구로 읽혔는지 보인다.
    private static Map<String, Object> shaped(Call call) {
        return FakeQuviData.json(Map.of("success", true, "data", Map.of(
                "sql", call.arguments().path("sql").asText() + " /* for " + call.who() + " */",
                "accessApplied", true,
                "placeholders", List.of("allowed_regions"),
                "rules", List.of(Map.of("table", "orders", "semanticTable", "orders", "type", "where")))));
    }

    @Test
    void eachParticipantCallsAsThemselvesWithOnlyTheListedArgumentAndNothingIsKept() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        post("/api/sessions/" + id + "/workflows/" + workflow + "/share", ADA);
        int nodes = jdbc.queryForObject("SELECT COUNT(*) FROM quring_node", Integer.class);
        int events = jdbc.queryForObject("SELECT COUNT(*) FROM quring_event", Integer.class);
        int texts = jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store", Integer.class);
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = ScreenToolRelayTest::shaped;

        Reply adas = post(screen(id), ADA, "{\"arguments\":{\"sql\":\"" + SQL + "\"},\"workflowId\":\"" + workflow + "\"}");
        Reply bobs = post(screen(id), BOB, "{\"arguments\":{\"sql\":\"" + SQL + "\"}}");

        assertThat(adas.status()).isEqualTo(200);
        assertThat(adas.body().path("result").path("sql").asText()).isEqualTo(SQL + " /* for ada */");
        assertThat(adas.body().path("result").path("accessApplied").asBoolean()).isTrue();
        assertThat(adas.body().path("result").path("placeholders").get(0).asText()).isEqualTo("allowed_regions");
        assertThat(adas.body().path("result").path("rules").get(0).path("type").asText()).isEqualTo("where");
        assertThat(adas.body().size()).as("the tool's data and nothing else").isEqualTo(1);
        assertThat(bobs.body().path("result").path("sql").asText()).as("Bob is read as Bob, not as the session's maker")
                .isEqualTo(SQL + " /* for bob */");
        assertThat(QUVI_DATA.calls).extracting(Call::token).containsExactly(TestPeople.MINTED + "ada",
                TestPeople.MINTED + "bob");
        assertThat(QUVI_DATA.calls).extracting(Call::tool).containsOnly("ShapedSql");
        assertThat(QUVI_DATA.calls).extracting(c -> c.arguments().toString())
                .containsOnly("{\"sql\":\"" + SQL + "\"}");

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_node", Integer.class)).isEqualTo(nodes);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_event", Integer.class)).isEqualTo(events);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store", Integer.class)).isEqualTo(texts);
        assertThat(jdbc.queryForList("SELECT content FROM quring_text_store", String.class))
                .noneMatch(text -> text.contains("allowed_regions"));

        List<Map<String, Object>> lines = jdbc.queryForList("SELECT actor, workflow_id, session_id"
                + " FROM quring_audit_log WHERE verb = 'TOOL_RESULT' AND target = 'ShapedSql' ORDER BY actor");
        assertThat(lines).extracting(l -> l.get("actor") + ":" + l.get("workflow_id"))
                .containsExactly("ada:" + workflow, "bob:null");
        assertThat(lines).allSatisfy(l -> assertThat(l.get("session_id")).isEqualTo(id));
    }

    @Test
    void aPersonOutsideTheSessionAndAWorkflowTheCallerCannotSeeNeverReachQuvi() throws Exception {
        String id = sessionWithBob();
        String adasAnswer = answeredBy(id, ADA);
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = ScreenToolRelayTest::shaped;

        Reply outsider = post(screen(id), EVE, "{\"arguments\":{\"sql\":\"SELECT 1\"}}");
        assertThat(outsider.status()).isEqualTo(404);
        assertThat(outsider.body().path("code").asText()).isEqualTo("session.notFound");

        Reply unshared = post(screen(id), BOB, "{\"arguments\":{\"sql\":\"SELECT 1\"},\"workflowId\":\"" + adasAnswer + "\"}");
        assertThat(unshared.status()).as("Ada's answer is not shared yet").isEqualTo(404);
        assertThat(unshared.body().path("code").asText()).isEqualTo("workflow.notFound");

        assertThat(QUVI_DATA.calls).isEmpty();
    }

    @Test
    void aToolNotMarkedForTheAppOrAnArgumentItsSchemaDoesNotDeclareNeverReachesQuvi() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = ScreenToolRelayTest::shaped;
        // 모델에게만 내는 도구 — 보는 쪽의 표시가 없다.
        QUVI_DATA.tools = List.of("AskData", "EditTable");

        for (String tool : List.of("AskData", "EditTable", "NotListed", "shapedsql", "ShapedSql%20")) {
            Reply reply = post("/api/sessions/" + id + "/screen/" + tool, ADA,
                    "{\"arguments\":{\"sql\":\"SELECT 1\"}}");
            assertThat(reply.status()).as(tool).isEqualTo(404);
            assertThat(reply.body().path("code").asText()).as(tool).isEqualTo("data.notFound");
        }
        for (String body : List.of(
                "{\"arguments\":{\"sql\":\"SELECT 1\",\"load\":true}}",
                "{\"arguments\":{\"sql\":\"SELECT 1\",\"cursor\":\"qh1.x\"}}",
                "{\"arguments\":{\"sql\":\"SELECT 1\",\"workflowId\":\"w-1\"}}",
                "{\"arguments\":{\"sql\":\"   \"}}",
                "{\"arguments\":{\"sql\":1}}",
                "{\"arguments\":{\"sql\":[\"SELECT 1\"]}}",
                "{\"arguments\":{\"sql\":null}}",
                "{\"arguments\":{}}",
                "{\"arguments\":[]}",
                "{\"arguments\":\"SELECT 1\"}",
                "{\"sql\":\"SELECT 1\"}",
                "{}")) {
            Reply reply = post(screen(id), ADA, body);
            assertThat(reply.status()).as(body).isEqualTo(400);
            assertThat(reply.body().path("code").asText()).as(body).isEqualTo("request.invalid");
        }
        assertThat(post(screen(id), ADA, "not json").status()).isEqualTo(400);

        assertThat(QUVI_DATA.calls).isEmpty();
    }

    @Test
    void whatTheScreenMayCallIsTheServersMarkNotTheToolsName() throws Exception {
        String id = sessionWithBob();
        Map<String, Object> source = FakeQuviData.object(Map.of("source", FakeQuviData.string()), List.of("source"));
        QUVI_DATA.listed = List.of(
                FakeQuviData.tool("PeekRows", List.of("app"), true, source, null),
                FakeQuviData.tool("TrimRows", List.of("model", "app"), false, source, null),
                FakeQuviData.tool("ShapedSql", null, true,
                        FakeQuviData.object(Map.of("sql", FakeQuviData.sql()), List.of("sql")), null),
                FakeQuviData.tool("PeekQuietly", List.of("model"), true, source, null));
        QUVI_DATA.answer = call -> "TrimRows".equals(call.tool()) && call.inputResponses().isMissingNode()
                ? Map.of("resultType", "input_required", "requestState", "qd1.trim", "inputRequests", Map.of(
                        "decision", Map.of("method", "elicitation/create", "params", Map.of("mode", "form",
                                "message", "Trim the rows?", "requestedSchema", Map.of("type", "object",
                                        "properties", Map.of("choice", Map.of("type", "string",
                                                "enum", List.of("approve", "decline"))),
                                        "required", List.of("choice"))))))
                : FakeQuviData.json(Map.of("success", true, "data", Map.of("peeked", call.tool())));

        Reply peeked = post("/api/sessions/" + id + "/screen/PeekRows", BOB, "{\"arguments\":{\"source\":\"orders\"}}");
        assertThat(peeked.status()).isEqualTo(200);
        assertThat(peeked.body().path("result").path("peeked").asText()).isEqualTo("PeekRows");
        assertThat(get("/api/sessions/" + id + "/data/PeekRows?source=orders", BOB).status())
                .as("a read the app may call is a workspace read too").isEqualTo(200);

        Reply trimmed = post("/api/sessions/" + id + "/screen/TrimRows", BOB, "{\"arguments\":{\"source\":\"orders\"}}");
        assertThat(trimmed.status()).isEqualTo(200);
        assertThat(trimmed.body().path("pending").path("message").asText())
                .as("a tool not marked read-only puts the server's question to the caller").isEqualTo("Trim the rows?");
        assertThat(trimmed.body().has("result")).isFalse();
        assertThat(get("/api/sessions/" + id + "/data/TrimRows?source=orders", BOB).status())
                .as("a tool not marked read-only is no workspace read").isEqualTo(404);

        for (String unmarked : List.of("ShapedSql", "PeekQuietly")) {
            Reply reply = post("/api/sessions/" + id + "/screen/" + unmarked, BOB,
                    "{\"arguments\":{\"source\":\"orders\"}}");
            assertThat(reply.status()).as(unmarked).isEqualTo(404);
            assertThat(reply.body().path("code").asText()).as(unmarked).isEqualTo("data.notFound");
        }
        assertThat(QUVI_DATA.calls).extracting(Call::tool).containsExactly("PeekRows", "PeekRows", "TrimRows");
    }

    // 계약의 틀린 화면 본문 — 도구의 inputSchema 로만 가를 수 있는 것도 있어 그 도구를 밝히는 서버를 붙여 거른다.
    @Test
    void theContractsInvalidScreenBodiesAreRefusedBeforeQuvi() throws Exception {
        String id = sessionWithBob();
        int read = 0;
        try (Stream<Path> files = Files.list(Path.of("..", "contracts", "fixtures", "invalid"))) {
            for (Path file : files.sorted().toList()) {
                String name = file.getFileName().toString();
                String tool = name.startsWith("web-agent.screen-request.release-") ? "GetReleaseForResult"
                        : name.startsWith("web-agent.screen-request.declare-") ? "DeclareInquiryPurpose"
                        : name.startsWith("web-agent.screen-request.") ? "ShapedSql"
                        : name.startsWith("web-agent.screen-answer-request.") ? "DeleteSavedSql/answer" : null;
                if (tool == null) {
                    continue;
                }
                Reply reply = post("/api/sessions/" + id + "/screen/" + tool, ADA, Files.readString(file));
                assertThat(reply.status()).as(name).isEqualTo(400);
                assertThat(reply.body().path("code").asText()).as(name).isEqualTo("request.invalid");
                read++;
            }
        }
        assertThat(read).isGreaterThanOrEqualTo(5);
        assertThat(QUVI_DATA.calls).isEmpty();
    }

    @Test
    void aRefusalOfQuviReachesTheScreenAsWritten() throws Exception {
        String id = sessionWithBob();

        QUVI_DATA.answer = call -> FakeQuviData.error("ShapedSql is hidden from this person by a Tool Policy.");
        Reply hidden = post(screen(id), BOB, "{\"arguments\":{\"sql\":\"SELECT 1\"}}");
        assertThat(hidden.status()).isEqualTo(403);
        assertThat(hidden.body().path("code").asText()).isEqualTo("data.refused");
        assertThat(hidden.body().path("message").asText()).isEqualTo("ShapedSql is hidden from this person by a Tool Policy.");

        QUVI_DATA.answer = call -> FakeQuviData.json(Map.of("success", false, "error", Map.of("message",
                "This SQL is not a SELECT.")));
        Reply rejected = post(screen(id), BOB, "{\"arguments\":{\"sql\":\"DELETE FROM orders\"}}");
        assertThat(rejected.status()).isEqualTo(403);
        assertThat(rejected.body().path("message").asText()).isEqualTo("This SQL is not a SELECT.");
    }

    @Test
    void aQuviThatDoesNotKnowTheToolIsAToolThatIsNotThereAndOtherFailuresStayBadGateways() throws Exception {
        String id = sessionWithBob();

        // 켜 둘 때만 내놓는 도구 — 꺼진 quvi-data 는 JSON-RPC error 로 모른다고 답한다.
        QUVI_DATA.rpcErrors = Map.of("ShapedSql", Map.of("code", -32602, "message", "Unknown tool: ShapedSql"));
        Reply absent = post(screen(id), BOB, "{\"arguments\":{\"sql\":\"SELECT 1\"}}");
        assertThat(absent.status()).isEqualTo(404);
        assertThat(absent.body().path("code").asText()).isEqualTo("data.notFound");

        QUVI_DATA.rpcErrors = Map.of("ShapedSql", Map.of("code", -32602, "message", "Invalid params: sql"));
        assertThat(post(screen(id), BOB, "{\"arguments\":{\"sql\":\"SELECT 1\"}}").status()).isEqualTo(502);

        QUVI_DATA.rpcErrors = Map.of("ShapedSql", Map.of("code", -32603, "message", "Unknown tool: ShapedSql"));
        Reply broken = post(screen(id), BOB, "{\"arguments\":{\"sql\":\"SELECT 1\"}}");
        assertThat(broken.status()).isEqualTo(502);
        assertThat(broken.body().path("code").asText()).isEqualTo("data.unavailable");
        assertThat(broken.body().toString()).as("the server's words are not passed on").doesNotContain("-32603");
    }

    @Test
    void aQuviThatCannotBeReachedIsABadGateway() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = call -> {
            throw new IllegalStateException("the fake falls over");
        };

        Reply reply = post(screen(id), BOB, "{\"arguments\":{\"sql\":\"SELECT 1\"}}");

        assertThat(reply.status()).isEqualTo(502);
        assertThat(reply.body().path("code").asText()).isEqualTo("data.unavailable");
    }

    // ColumnStats 의 실제 모양 — 값에 부른 사람을 넣어 누구로 세었는지 보인다.
    private static Map<String, Object> counted(Call call) {
        Map<String, Object> nullGroup = new HashMap<>();
        nullGroup.put("value", null);
        nullGroup.put("count", 4);
        return FakeQuviData.json(Map.of("success", true, "data", Map.of(
                "column", call.arguments().path("column").asText(),
                "values", List.of(Map.of("value", "East for " + call.who(), "count", 1200), nullGroup),
                "truncated", false,
                "accessApplied", true,
                "accessNotices", List.of("Counted within the rows your access allows."),
                "accessRules", List.of(Map.of("table", "orders", "type", "where")))));
    }

    @Test
    void columnStatsIsCalledAsTheCallerWithOnlyTableAndColumn() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = ScreenToolRelayTest::counted;

        Reply adas = post(columnStats(id), ADA,
                "{\"arguments\":{\"table\":\"orders\",\"column\":\"region\"}}");
        Reply bobs = post(columnStats(id), BOB, "{\"arguments\":{\"table\":\"orders\",\"column\":\"region\"}}");

        assertThat(adas.status()).isEqualTo(200);
        JsonNode result = adas.body().path("result");
        assertThat(result.path("column").asText()).isEqualTo("region");
        assertThat(result.path("values").get(0).path("value").asText()).isEqualTo("East for ada");
        assertThat(result.path("values").get(1).path("value").isNull()).as("the NULL group stays null").isTrue();
        assertThat(result.path("values").get(1).path("count").asLong()).isEqualTo(4);
        assertThat(result.path("accessNotices").get(0).asText()).isEqualTo("Counted within the rows your access allows.");
        assertThat(bobs.body().path("result").path("values").get(0).path("value").asText()).isEqualTo("East for bob");
        assertThat(QUVI_DATA.calls).extracting(Call::token).containsExactly(TestPeople.MINTED + "ada",
                TestPeople.MINTED + "bob");
        assertThat(QUVI_DATA.calls).extracting(Call::tool).containsOnly("ColumnStats");
        assertThat(QUVI_DATA.calls).extracting(c -> c.arguments().toString()).containsExactly(
                "{\"table\":\"orders\",\"column\":\"region\"}",
                "{\"table\":\"orders\",\"column\":\"region\"}");
    }

    @Test
    void columnStatsWithoutTableOrColumnOrWithAnArgumentItDoesNotListNeverReachesQuvi() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = ScreenToolRelayTest::counted;

        for (String body : List.of(
                "{\"arguments\":{\"table\":\"orders\"}}",
                "{\"arguments\":{\"column\":\"region\"}}",
                "{\"arguments\":{\"table\":\"orders\",\"column\":\"  \"}}",
                "{\"arguments\":{\"table\":\"orders\",\"column\":\"region\",\"schema\":\"sales\"}}",
                "{\"arguments\":{\"table\":\"orders\",\"column\":\"region\",\"universeSourceId\":\"3\"}}",
                "{\"arguments\":{\"table\":\"orders\",\"column\":\"region\",\"userId\":\"bob\"}}",
                "{\"arguments\":{\"table\":\"orders\",\"column\":\"region\",\"sql\":\"SELECT 1\"}}",
                "{\"arguments\":{\"table\":\"orders\",\"column\":[\"region\"]}}")) {
            Reply reply = post(columnStats(id), ADA, body);
            assertThat(reply.status()).as(body).isEqualTo(400);
            assertThat(reply.body().path("code").asText()).as(body).isEqualTo("request.invalid");
        }

        assertThat(QUVI_DATA.calls).isEmpty();
    }

    private static Map<String, Object> page(Call call) {
        return FakeQuviData.json(Map.of("success", true, "data", Map.of(
                "tableName", call.arguments().path("table").asText(),
                "columns", List.of(Map.of("name", "region", "dataType", "VARCHAR", "numeric", false)),
                "rows", List.of(List.of("East for " + call.who())),
                "truncated", true,
                "accessApplied", false,
                "accessNotices", List.of())));
    }

    @Test
    void tablePreviewPassesItsSortAndFiltersAsStructuredArgumentsAsTheCaller() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = ScreenToolRelayTest::page;

        Reply adas = post(tablePreview(id), ADA, "{\"arguments\":{\"table\":\"orders\",\"limit\":300,"
                + "\"offset\":300,\"sort\":{\"column\":\"amount\",\"direction\":\"desc\"},\"filters\":["
                + "{\"column\":\"region\",\"values\":[\"East\",\"it's\",\"\"],\"includeNull\":false},"
                + "{\"column\":\"channel\",\"includeNull\":true}]}}");
        Reply bobs = post(tablePreview(id), BOB, "{\"arguments\":{\"table\":\"orders\"}}");

        assertThat(adas.status()).isEqualTo(200);
        assertThat(adas.body().path("result").path("rows").get(0).get(0).asText()).isEqualTo("East for ada");
        assertThat(adas.body().path("result").path("truncated").asBoolean()).isTrue();
        assertThat(bobs.body().path("result").path("rows").get(0).get(0).asText()).isEqualTo("East for bob");
        assertThat(QUVI_DATA.calls).extracting(Call::token).containsExactly(TestPeople.MINTED + "ada",
                TestPeople.MINTED + "bob");
        assertThat(QUVI_DATA.calls).extracting(Call::tool).containsOnly("TablePreview");
        // 값은 SQL 이 아니라 구조로 간다 — 따옴표가 든 값도 준 글 그대로다. schema 에 맞은 인자는 준 그대로 간다.
        assertThat(QUVI_DATA.calls).extracting(c -> c.arguments().toString()).containsExactly(
                "{\"table\":\"orders\",\"limit\":300,\"offset\":300,"
                        + "\"sort\":{\"column\":\"amount\",\"direction\":\"desc\"},\"filters\":["
                        + "{\"column\":\"region\",\"values\":[\"East\",\"it's\",\"\"],\"includeNull\":false},"
                        + "{\"column\":\"channel\",\"includeNull\":true}]}",
                "{\"table\":\"orders\"}");
    }

    @Test
    void tablePreviewWithAMisshapenArgumentNeverReachesQuvi() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = ScreenToolRelayTest::page;

        for (String arguments : List.of(
                "{\"limit\":300}",
                "{\"table\":\"orders\",\"schema\":\"sales\"}",
                "{\"table\":\"orders\",\"limit\":-1}",
                "{\"table\":\"orders\",\"limit\":1.5}",
                "{\"table\":\"orders\",\"offset\":\"300\"}",
                "{\"table\":\"orders\",\"sort\":\"amount\"}",
                "{\"table\":\"orders\",\"sort\":{\"direction\":\"desc\"}}",
                "{\"table\":\"orders\",\"sort\":{\"column\":\"amount\",\"direction\":\"sideways\"}}",
                "{\"table\":\"orders\",\"sort\":{\"column\":\"amount\",\"userId\":\"bob\"}}",
                "{\"table\":\"orders\",\"filters\":{\"column\":\"region\"}}",
                "{\"table\":\"orders\",\"filters\":[{\"values\":[\"East\"]}]}",
                "{\"table\":\"orders\",\"filters\":[{\"column\":\"region\",\"values\":[1]}]}",
                "{\"table\":\"orders\",\"filters\":[{\"column\":\"region\",\"values\":[null]}]}",
                "{\"table\":\"orders\",\"filters\":[{\"column\":\"region\",\"values\":\"East\"}]}",
                "{\"table\":\"orders\",\"filters\":[{\"column\":\"region\",\"includeNull\":\"yes\"}]}",
                "{\"table\":\"orders\",\"filters\":[{\"column\":\"region\",\"sql\":\"1=1\"}]}",
                "{\"table\":\"orders\",\"universeSourceId\":3}",
                "{\"table\":\"orders\",\"sql\":\"SELECT 1\"}")) {
            Reply reply = post(tablePreview(id), ADA, "{\"arguments\":" + arguments + "}");
            assertThat(reply.status()).as(arguments).isEqualTo(400);
            assertThat(reply.body().path("code").asText()).as(arguments).isEqualTo("request.invalid");
        }

        assertThat(QUVI_DATA.calls).isEmpty();
    }

    // 선언은 quvi 가 준 키를 그대로 돌려보낼 뿐이다 — 그 도구의 schema 가 밝힌 글의 목록만, 상한 안에서.
    @Test
    void aDeclarationCarriesItsKeysAsAListOfTextsOnly() throws Exception {
        String id = sessionWithBob();
        String declare = "/api/sessions/" + id + "/screen/DeclareInquiryPurpose";
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = call -> FakeQuviData.json(Map.of("success", true, "data", Map.of("declared", 2)));

        for (String arguments : List.of(
                "{\"code\":\"ANALYSIS\",\"keys\":\"Q:w-1\"}",
                "{\"code\":\"ANALYSIS\",\"keys\":[]}",
                "{\"code\":\"ANALYSIS\",\"keys\":[\"Q:w-1\",1]}",
                "{\"code\":\"ANALYSIS\",\"keys\":[\"Q:w-1\"],\"userId\":\"bob\"}",
                "{\"code\":\"ANALYSIS\",\"keys\":" + manyKeys(501) + "}",
                "{\"keys\":[\"Q:w-1\"]}")) {
            Reply reply = post(declare, ADA, "{\"arguments\":" + arguments + "}");
            assertThat(reply.status()).as(arguments).isEqualTo(400);
            assertThat(reply.body().path("code").asText()).as(arguments).isEqualTo("request.invalid");
        }
        assertThat(QUVI_DATA.calls).isEmpty();

        post(declare, ADA, "{\"arguments\":{\"code\":\"ANALYSIS\",\"keys\":[\"Q:w-1\",\"I:7\"]}}");

        assertThat(QUVI_DATA.calls).singleElement().satisfies(call -> {
            assertThat(call.tool()).isEqualTo("DeclareInquiryPurpose");
            assertThat(call.arguments().path("keys")).extracting(JsonNode::asText).containsExactly("Q:w-1", "I:7");
        });
    }

    private static String manyKeys(int count) {
        StringBuilder keys = new StringBuilder("[");
        for (int i = 0; i < count; i++) {
            keys.append(i == 0 ? "" : ",").append("\"I:").append(i).append('"');
        }
        return keys.append(']').toString();
    }

    private static String tablePreview(String id) {
        return "/api/sessions/" + id + "/screen/" + "TablePreview";
    }

    private static String screen(String id) {
        return "/api/sessions/" + id + "/screen/" + "ShapedSql";
    }

    private static String columnStats(String id) {
        return "/api/sessions/" + id + "/screen/" + "ColumnStats";
    }
}
