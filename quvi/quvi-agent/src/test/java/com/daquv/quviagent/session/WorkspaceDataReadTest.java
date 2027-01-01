package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — 대화의 작업 공간이 quvi-data 에 묻는 것은 부른 사람의 일이다: quvi-data 는 그 사람이 지금 계정으로 찍은 토큰을 받고
 * (대화를 만든 사람·답을 요청한 사람의 것이 아니다), 감사 줄에 그 사람과 도구가 남는다. 읽기는 quvi-data 가 앱이 부른다고·아무것도
 * 바꾸지 않는다고 밝힌 도구만, 문장 실행은 SQL 문장을 받는다고 밝힌 인자가 있는 도구만이고, 인자는 그 도구의 inputSchema 가 밝힌
 * 것만이다 — 그 밖의 도구·인자는 quvi-data 에 닿지 않고, 참가자가 아닌 사람·보이지 않는 Workflow 도 닿지 않는다. 쓰기 SQL 은 묻지
 * 않고 확인을 거절해 돌지 않으며, 읽은 행은 agent 의 어디에도 남지 않는다. SQL 하한선은 면을 막지 않고, 문장은 화면이 쓴다 — 면은
 * 문장을 짓지 않는다. 오케스트레이터가 SQL 을 받는 도구로 돌린 문장은 그 호출처럼 요청자에게만 서고 공유로 건너가지 않는다.
 */
class WorkspaceDataReadTest extends QuviDataSessionTestBase {

    private static final String CURSOR = "qh1.next-page";

    // 도구마다 quvi-data 의 실제 모양을 흉내 낸다 — 조회는 성공 봉투, SQL 은 맨 쪽. 값에 부른 사람을 넣어 누구로 읽혔는지 보인다.
    private static Map<String, Object> asCaller(Call call) {
        String who = call.who();
        return switch (call.tool()) {
            case "ListTables" -> FakeQuviData.json(Map.of("success", true, "data",
                    Map.of("tables", List.of(Map.of("name", "orders_" + who)), "count", 1)));
            case "GetTableSchema", "RetrieveCodeMapping" -> FakeQuviData.json(Map.of("success", true, "data",
                    Map.of("seenAs", who)));
            case "ExecuteSql" -> {
                Map<String, Object> page = new LinkedHashMap<>();
                page.put("columns", List.of(Map.of("name", "region", "type", "VARCHAR"), "sales"));
                page.put("rows", List.of(List.of("rows for " + who, 1)));
                page.put("rowCount", 2);
                page.put("notice", "rows hold rows 1 to 1 and more follow — call ExecuteSql again with only this cursor");
                if (call.arguments().has("cursor")) {
                    page.put("offset", 1);
                } else {
                    page.put("cursor", CURSOR);
                    page.put("resolvedNames", List.of(Map.of("kind", "TABLE", "from", "orders", "to", "sales.orders")));
                }
                yield FakeQuviData.json(Map.of("success", true, "data", page));
            }
            default -> FakeQuviData.error("not a workspace tool: " + call.tool());
        };
    }

    @Test
    void eachParticipantReadsAsThemselvesWithOnlyTheDeclaredArgumentsAndNothingIsKept() throws Exception {
        // Bob 도 SQL 을 쓰는 사람이다 — 하한선은 따로 잠근다.
        TestPermissions.role(jdbc, "bob", "UNIVERSE_ADMIN");
        String id = sessionWithBob();
        QUVI_DATA.answer = WorkspaceDataReadTest::asCaller;

        Reply adas = get(data(id, "ListTables"), ADA);
        Reply bobs = get(data(id, "ListTables"), BOB);

        assertThat(adas.status()).isEqualTo(200);
        assertThat(adas.body().path("result").path("tables").get(0).path("name").asText()).isEqualTo("orders_ada");
        assertThat(bobs.body().path("result").path("tables").get(0).path("name").asText())
                .as("Bob is read as Bob, not as the person who made the session").isEqualTo("orders_bob");
        assertThat(QUVI_DATA.calls).extracting(Call::token).containsExactly(TestPeople.MINTED + "ada",
                TestPeople.MINTED + "bob");
        assertThat(QUVI_DATA.calls.get(0).arguments().size()).isZero();

        // 쿼리의 칸은 그 도구의 schema 가 밝힌 꼴로 읽는다 — 배열 칸은 되풀이한 값을, 정수 칸은 수로, 빈 값은 없는 것으로.
        get(data(id, "GetTableSchema") + "?tables=orders&tables=customers&tables=%20", BOB);
        get(data(id, "RetrieveCodeMapping") + "?columnHint=orders.region&topK=5&codeValues=N1&codeValues=N2", BOB);
        assertThat(QUVI_DATA.calls.get(2).arguments().toString()).isEqualTo("{\"tables\":[\"orders\",\"customers\"]}");
        assertThat(QUVI_DATA.calls.get(3).arguments().toString())
                .isEqualTo("{\"columnHint\":\"orders.region\",\"topK\":5,\"codeValues\":[\"N1\",\"N2\"]}");

        Reply first = post(data(id, "ExecuteSql"), BOB, "{\"sql\":\"SELECT region, sales FROM orders\",\"load\":true,"
                + "\"resultIndex\":0,\"offset\":40}");
        assertThat(first.status()).isEqualTo(200);
        assertThat(QUVI_DATA.calls.get(4).arguments().toString())
                .as("load and the session's read-on numbers never reach the data server")
                .isEqualTo("{\"sql\":\"SELECT region, sales FROM orders\"}");
        assertThat(first.body().path("rows").get(0).get(0).asText()).isEqualTo("rows for bob");
        assertThat(first.body().path("columns").get(0).path("type").asText()).isEqualTo("VARCHAR");
        assertThat(first.body().path("columns").get(1).has("type")).isFalse();
        assertThat(first.body().path("cursor").asText()).isEqualTo(CURSOR);
        assertThat(first.body().path("resolvedNames").get(0).path("to").asText()).isEqualTo("sales.orders");
        assertThat(first.body().has("notice")).as("the notice is words for a model").isFalse();

        Reply next = post(data(id, "ExecuteSql"), BOB, "{\"cursor\":\"" + CURSOR + "\"}");
        assertThat(QUVI_DATA.calls.get(5).arguments().toString()).isEqualTo("{\"cursor\":\"" + CURSOR + "\"}");
        assertThat(next.body().path("offset").asLong()).isEqualTo(1);
        assertThat(next.body().has("cursor")).as("no rows remain").isFalse();

        List<String> kept = jdbc.queryForList("SELECT content FROM quring_text_store", String.class);
        assertThat(kept).noneMatch(text -> text.contains("rows for") || text.contains("orders_"));

        List<Map<String, Object>> lines = jdbc.queryForList("SELECT actor, target, workflow_id, session_id"
                + " FROM quring_audit_log WHERE verb = 'TOOL_RESULT' ORDER BY logged_at");
        assertThat(lines).extracting(l -> l.get("actor") + ":" + l.get("target")).containsExactlyInAnyOrder(
                "ada:ListTables", "bob:ListTables", "bob:GetTableSchema", "bob:RetrieveCodeMapping",
                "bob:ExecuteSql", "bob:ExecuteSql");
        assertThat(lines).allSatisfy(l -> {
            assertThat(l.get("session_id")).isEqualTo(id);
            assertThat(l.get("workflow_id")).as("no workspace slot was named").isNull();
        });
    }

    @Test
    void aToolOrMethodOutsideTheListAndAPersonOutsideTheSessionNeverReachTheDataServer() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = WorkspaceDataReadTest::asCaller;

        // 모델에게만 내는 도구(표시 없음), 없는 도구, 이름이 다른 도구, 바꿀 수 있는 도구(readOnlyHint 가 거짓)는 읽기가 아니다.
        QUVI_DATA.tools = List.of("AskData", "CreateDataEndpoint");
        for (String tool : List.of("AskData", "EditTable", "CreateDataEndpoint", "listtables", "ExecuteSql")) {
            Reply reply = get(data(id, tool) + "?sql=DELETE%20FROM%20orders", ADA);
            assertThat(reply.status()).as("GET " + tool).isEqualTo(404);
            assertThat(reply.body().path("code").asText()).as("GET " + tool).isEqualTo("data.notFound");
        }
        for (String tool : List.of("ListTables", "GetTableSchema", "AskData", "EditTable")) {
            assertThat(post(data(id, tool), ADA, "{\"sql\":\"SELECT 1\"}").status()).as("POST " + tool).isEqualTo(404);
        }
        Reply outsider = get(data(id, "ListTables"), EVE);
        assertThat(outsider.status()).isEqualTo(404);
        assertThat(outsider.body().path("code").asText()).isEqualTo("session.notFound");
        assertThat(post(data(id, "ExecuteSql"), EVE, "{\"sql\":\"SELECT 1\"}").status()).isEqualTo(404);

        assertThat(get(data(id, "GetTableSchema"), ADA).body().path("code").asText()).isEqualTo("request.invalid");
        assertThat(get(data(id, "RetrieveCodeMapping") + "?topK=many", ADA).status()).isEqualTo(400);
        assertThat(get(data(id, "RetrieveCodeMapping") + "?columnHint=orders.region&versionId=3", ADA).status())
                .as("an argument the schema does not declare").isEqualTo(400);
        assertThat(get(data(id, "GetResultPage") + "?index=0", ADA).status())
                .as("a result is the screen's place, not quvi's coordinate").isEqualTo(400);
        assertThat(post(data(id, "ExecuteSql"), ADA, "{\"sql\":\"SELECT 1\",\"cursor\":\"" + CURSOR + "\"}").status())
                .isEqualTo(400);
        assertThat(post(data(id, "ExecuteSql"), ADA, "{\"load\":true}").status()).isEqualTo(400);

        assertThat(QUVI_DATA.calls).isEmpty();
    }

    @Test
    void aWriteIsNotRunItsConfirmationIsDeclinedAndARefusalReachesTheScreenAsWritten() throws Exception {
        // Bob 도 SQL 을 쓰는 사람이다 — 하한선은 따로 잠근다.
        TestPermissions.role(jdbc, "bob", "UNIVERSE_ADMIN");
        String id = sessionWithBob();
        QUVI_DATA.answer = call -> call.inputResponses().isMissingNode()
                ? Map.of("resultType", "input_required", "requestState", "rs-1", "inputRequests", Map.of("confirm",
                        Map.of("method", "elicitation/create", "params", Map.of("mode", "form",
                                "message", "Delete rows from orders?", "requestedSchema", Map.of("type", "object",
                                        "properties", Map.of("choice", Map.of("type", "string",
                                                "enum", List.of("approve", "decline"))),
                                        "required", List.of("choice"))))))
                : FakeQuviData.error("declined — nothing ran");

        Reply write = post(data(id, "ExecuteSql"), BOB, "{\"sql\":\"DELETE FROM orders\"}");

        assertThat(write.status()).isEqualTo(403);
        assertThat(write.body().path("code").asText()).isEqualTo("data.refused");
        assertThat(QUVI_DATA.calls).hasSize(2);
        assertThat(QUVI_DATA.calls.get(1).inputResponses().path("confirm").path("action").asText())
                .as("the screen cannot ask, so the confirmation is declined").isEqualTo("decline");
        assertThat(QUVI_DATA.calls).noneMatch(c -> "accept".equals(c.inputResponses().path("confirm").path("action")
                .asText()));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_node", Integer.class))
                .as("no confirmation was put to anyone in the session").isZero();

        QUVI_DATA.answer = call -> FakeQuviData.error("Only a SELECT runs here — nothing was written.");
        Reply refused = post(data(id, "ExecuteSql"), BOB, "{\"sql\":\"UPDATE orders SET amount = 0\"}");
        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.body().path("message").asText()).isEqualTo("Only a SELECT runs here — nothing was written.");

        QUVI_DATA.answer = call -> FakeQuviData.json(Map.of("rejected", Map.of("error", "statement_refused",
                "message", "Only one statement runs at a time."), "rowCount", 0));
        Reply rejected = post(data(id, "ExecuteSql"), BOB, "{\"sql\":\"SELECT 1; SELECT 2\"}");
        assertThat(rejected.status()).isEqualTo(403);
        assertThat(rejected.body().path("message").asText()).isEqualTo("Only one statement runs at a time.");
    }

    @Test
    void theWorkflowAWorkspaceSlotNamesMustBeOneOfThisSessionTheCallerSees() throws Exception {
        String id = sessionWithBob();
        String adasAnswer = answeredBy(id, ADA);
        String elsewhere = post("/api/sessions", ADA, "{\"clientRequestId\":\"r-" + System.nanoTime() + "\"}").body()
                .path("id").asText();
        String elsewhereAnswer = answeredBy(elsewhere, ADA);
        QUVI_DATA.answer = WorkspaceDataReadTest::asCaller;

        Reply bobs = get(data(id, "ListTables") + "?workflowId=" + adasAnswer, BOB);
        assertThat(bobs.status()).as("Ada's answer is not shared yet").isEqualTo(404);
        assertThat(bobs.body().path("code").asText()).isEqualTo("workflow.notFound");
        assertThat(post(data(id, "ExecuteSql"), ADA,
                "{\"sql\":\"SELECT 1\",\"workflowId\":\"" + elsewhereAnswer + "\"}").status())
                .as("a Workflow of another session").isEqualTo(404);
        assertThat(QUVI_DATA.calls).isEmpty();

        assertThat(get(data(id, "ListTables") + "?workflowId=" + adasAnswer, ADA).status()).isEqualTo(200);
        post("/api/sessions/" + id + "/workflows/" + adasAnswer + "/share", ADA);
        assertThat(get(data(id, "ListTables") + "?workflowId=" + adasAnswer, BOB).status())
                .as("shared, Bob sees it and reads as himself").isEqualTo(200);

        List<Map<String, Object>> lines = jdbc.queryForList("SELECT actor, workflow_id FROM quring_audit_log"
                + " WHERE verb = 'TOOL_RESULT' AND target = 'ListTables' ORDER BY logged_at");
        assertThat(lines).extracting(l -> l.get("actor") + ":" + l.get("workflow_id"))
                .containsExactlyInAnyOrder("ada:" + adasAnswer, "bob:" + adasAnswer);
    }

    @Test
    void theSqlFloorHidesTheEditorButLeavesTheSurfaceOpenAndEveryRunIsTheCallers() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = WorkspaceDataReadTest::asCaller;

        // 하한선은 화면의 개념을 가를 뿐 권한이 아니다 — 막는 것은 quvi-data 가 이 사람으로 정한다.
        assertThat(post(data(id, "ExecuteSql"), BOB, "{\"sql\":\"SELECT region FROM orders\"}").status()).isEqualTo(200);
        assertThat(QUVI_DATA.calls.get(0).token()).isEqualTo(TestPeople.MINTED + "bob");

        // 표 미리보기의 문장도 화면이 쓴다 — 면은 받은 문장을 그 도구가 SQL 을 받는다고 밝힌 인자로 보낼 뿐이다.
        Reply preview = post(data(id, "ExecuteSql"), BOB, "{\"sql\":\"SELECT * FROM sales.주문_2026\"}");
        assertThat(preview.status()).isEqualTo(200);
        assertThat(QUVI_DATA.calls.get(1).arguments().toString()).isEqualTo("{\"sql\":\"SELECT * FROM sales.주문_2026\"}");
        assertThat(post(data(id, "ExecuteSql"), BOB, "{\"cursor\":\"" + CURSOR + "\"}").status()).isEqualTo(200);
        assertThat(get(data(id, "ListTables"), BOB).status()).isEqualTo(200);
        assertThat(get(data(id, "GetTableSchema") + "?tables=orders", BOB).status()).isEqualTo(200);
        assertThat(QUVI_DATA.calls).hasSize(5).allSatisfy(c -> assertThat(c.token()).isEqualTo(TestPeople.MINTED + "bob"));
    }

    @Test
    void theSurfaceWritesNoStatementOfItsOwn() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = WorkspaceDataReadTest::asCaller;

        for (String body : List.of("{\"table\":\"orders\"}", "{\"table\":\"orders\",\"cursor\":\"" + CURSOR + "\"}",
                "{\"table\":" + JsonMappers.DEFAULT.writeValueAsString("orders; DROP TABLE orders") + "}")) {
            Reply reply = post(data(id, "ExecuteSql"), ADA, body);
            assertThat(reply.status()).as(body).isEqualTo(400);
            assertThat(reply.body().path("code").asText()).as(body).isEqualTo("request.invalid");
        }
        assertThat(QUVI_DATA.calls).isEmpty();
    }

    @Test
    void aStatementGoesToTheArgumentTheServerMarksAsSqlWhateverTheToolIsCalled() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.listed = List.of(FakeQuviData.tool("RunStatement", List.of("app"), false,
                FakeQuviData.object(Map.of("statement", FakeQuviData.sql(), "cursor", FakeQuviData.string()),
                        List.of()), null),
                FakeQuviData.tool("Peek", List.of("app"), true,
                        FakeQuviData.object(Map.of("sql", FakeQuviData.string()), List.of()), null));
        QUVI_DATA.answer = call -> FakeQuviData.json(Map.of("columns", List.of("n"), "rows", List.of(List.of(1))));

        Reply ran = post(data(id, "RunStatement"), BOB, "{\"sql\":\"SELECT 1\"}");
        assertThat(ran.status()).isEqualTo(200);
        assertThat(ran.body().path("rows").get(0).get(0).asInt()).isEqualTo(1);
        assertThat(QUVI_DATA.calls.get(0).arguments().toString()).isEqualTo("{\"statement\":\"SELECT 1\"}");
        assertThat(post(data(id, "Peek"), BOB, "{\"sql\":\"SELECT 1\"}").status())
                .as("an argument named sql that the server does not mark as SQL takes no statement").isEqualTo(404);
        assertThat(QUVI_DATA.calls).hasSize(1);
    }

    @Test
    void theStatementOfADirectSqlCallStaysWithTheRequesterBeforeAndAfterSharing() throws Exception {
        // Bob 도 하한선 위에 둔다 — 그가 못 보는 까닭이 하한선이 아니라 요청자의 자리임을 보이려고.
        TestPermissions.role(jdbc, "bob", "UNIVERSE_ADMIN");
        // 문장은 루프가 그 도구의 SQL 인자에서 실어 둔 것이다 — 도구의 이름은 보지 않는다.
        adapter.toolCall = new Entry.ToolCall("call-sql", "RunStatement", Map.of("statement", "SELECT region FROM orders"),
                "completed", "{\"columns\":[\"region\"],\"rows\":[[\"North\"]]}", Instant.now(), Instant.now(),
                null, null).withSql("SELECT region FROM orders");
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);

        assertThat(sqlOfCalls(get("/api/sessions/" + id + "/entries", ADA).body()))
                .containsExactly("SELECT region FROM orders");
        assertThat(sqlOfCalls(get("/api/sessions/" + id + "/entries", BOB).body())).isEmpty();
        post("/api/sessions/" + id + "/workflows/" + workflow + "/share", ADA);
        assertThat(get("/api/sessions/" + id + "/entries", BOB).body().toString())
                .as("a call without tables is not shared").doesNotContain("SELECT region FROM orders");
    }

    private static List<String> sqlOfCalls(JsonNode page) {
        List<String> found = new ArrayList<>();
        for (JsonNode e : page.path("entries")) {
            if ("toolCall".equals(e.path("type").asText()) && e.hasNonNull("sql")) {
                found.add(e.get("sql").asText());
            }
        }
        return found;
    }

    private static String data(String id, String tool) {
        return "/api/sessions/" + id + "/data/" + tool;
    }
}
