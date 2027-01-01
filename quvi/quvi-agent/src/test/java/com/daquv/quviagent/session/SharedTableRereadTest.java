package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.identity.TestPeople;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — 답 속의 데이터 표는 좌표로만 남고, 펼치는 사람의 신원으로 quvi-data 에서 다시 읽힌다: A 가 받은 표를 공유받은 B 가
 * 펼치면 quvi-data 는 B 의 토큰을 받고 B 의 행을 낸다. 화면용 표의 행은 agent DB 에 남지 않고, quvi-data 의 거절은 그 글 그대로
 * 화면에 간다. 답의 SQL 과 실패한 항목은 Universe Admin 이상에게만 서고, 펼치는 자리는 그 사람에게 선 목록의 자리다.
 */
class SharedTableRereadTest extends QuviDataSessionTestBase {

    // quvi-data 의 결과 좌표 — 이 agent 의 Workflow 가 아니다.
    private static final String QUVI_WORKFLOW = "wf-quvi-1";

    @BeforeEach
    void answerWithATable() {
        adapter.toolCall = new Entry.ToolCall("call-1", "AskData", Map.of("question", "sales by region"), "completed",
                "{\"workflowId\":\"" + QUVI_WORKFLOW + "\",\"sqls\":[{\"index\":0,\"sample\":[[\"ada-sample\"]]}]}",
                Instant.now(), Instant.now(), null, null, null,
                List.of(new Entry.ResultTable(QUVI_WORKFLOW, 0, List.of("region", "sales"), 2, false, null, null,
                                false, null, "SELECT region, sales FROM orders", null, null, null,
                                List.of(Map.of("table", "orders", "type", "ROW")),
                                Map.of("csv", "https://quvi.example/files/rows/t0", "xlsx",
                                        "https://quvi.example/files/rows/t1")),
                        new Entry.ResultTable(QUVI_WORKFLOW, 1, null, null, false, null, null, false, null, null, null,
                                "SQL_ERROR: bad", null, null, null)));
    }

    @Test
    void aSharedTableOpensAsWhoeverOpensItAndItsRowsAreNotKept() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        String path = tablePath(id, workflow);

        JsonNode adasCall = toolCallIn(get("/api/sessions/" + id + "/entries", ADA).body().path("entries"));
        assertThat(adasCall.path("tables").get(0).path("accessRules").get(0).path("table").asText())
                .as("Ada sees the rules that went into her own run").isEqualTo("orders");
        assertThat(adasCall.path("tables").get(0).path("sql").asText())
                .as("Ada is a Universe Admin — the SQL is hers to see").isEqualTo("SELECT region, sales FROM orders");
        assertThat(adasCall.path("tables").get(1).path("error").asText()).isEqualTo("SQL_ERROR: bad");

        JsonNode bobsEntries = get("/api/sessions/" + id + "/entries", BOB).body().path("entries");
        assertThat(bobsEntries).extracting(e -> e.path("type").asText()).doesNotContain("toolCall");
        Reply beforeShare = get(path, BOB);
        assertThat(beforeShare.status()).as("not shared yet: as if there were no table").isEqualTo(404);
        assertThat(beforeShare.body().path("code").asText()).isEqualTo("table.notFound");
        assertThat(QUVI_DATA.calls).isEmpty();

        Reply adas = get(path + "?offset=0&limit=50", ADA);
        assertThat(adas.status()).isEqualTo(200);
        assertThat(adas.body().path("rows").get(0).get(0).asText()).isEqualTo("rows for ada");

        assertThat(post("/api/sessions/" + id + "/workflows/" + workflow + "/share", ADA).body().path("shared").asInt())
                .as("the answer and the call that holds its table").isEqualTo(2);
        JsonNode call = toolCallIn(get("/api/sessions/" + id + "/entries", BOB).body().path("entries"));
        assertThat(call).as("Bob now sees the table's head").isNotNull();
        assertThat(call.path("tables").get(0).path("columns")).extracting(c -> c.path("name").asText())
                .containsExactly("region", "sales");
        assertThat(call.path("tables").get(0).has("sql")).as("Bob holds no role — SQL is not in his world").isFalse();
        assertThat(call.path("tables")).as("nor the failed item").hasSize(1);
        assertThat(call.path("tables").get(0).has("accessRules"))
                .as("Ada's rules are not Bob's — he is read under his own").isFalse();
        assertThat(call.path("tables").get(0).path("downloads").path("csv").asText())
                .as("a file link opens as whoever opens it, so it goes on a shared view too")
                .isEqualTo("https://quvi.example/files/rows/t0");
        assertThat(call.path("tables").get(0).path("rowCount").asLong()).isEqualTo(2);
        assertThat(call.path("tables").get(0).has("rows")).isFalse();

        Reply bobs = get(path, BOB);
        assertThat(bobs.status()).isEqualTo(200);
        assertThat(bobs.body().path("rows").get(0).get(0).asText()).as("Bob's rows, not Ada's").isEqualTo("rows for bob");
        // 읽는 사람의 이름으로 quring 이 찍은 토큰이다 — 요청에 실린 토큰이 넘어가지 않는다.
        assertThat(QUVI_DATA.calls).extracting(Call::token).containsExactly(TestPeople.MINTED + "ada",
                TestPeople.MINTED + "bob");
        assertThat(QUVI_DATA.calls).allSatisfy(r -> {
            assertThat(r.arguments().path("workflowId").asText()).isEqualTo(QUVI_WORKFLOW);
            assertThat(r.arguments().path("index").asInt()).isZero();
        });
        assertThat(QUVI_DATA.calls.get(0).arguments().path("limit").asInt()).isEqualTo(50);

        List<String> kept = jdbc.queryForList("SELECT content FROM quring_text_store", String.class);
        assertThat(kept).noneMatch(text -> text.contains("rows for ada") || text.contains("rows for bob"));
    }

    @Test
    void aRefusalFromTheDataServerReachesTheScreenAsItWasWritten() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        post("/api/sessions/" + id + "/workflows/" + workflow + "/share", ADA);
        QUVI_DATA.refuse = "'workflowId' is not one you may read";

        Reply refused = get(tablePath(id, workflow), BOB);

        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.body().path("code").asText()).isEqualTo("table.refused");
        assertThat(refused.body().path("message").asText()).isEqualTo("'workflowId' is not one you may read");
        int reads = QUVI_DATA.calls.size();
        assertThat(get("/api/sessions/" + id + "/workflows/" + workflow + "/nodes/call-1/tables/1", ADA).status())
                .as("a failed item has no rows to open").isEqualTo(404);
        assertThat(QUVI_DATA.calls).hasSize(reads);
        assertThat(get("/api/sessions/" + id + "/workflows/" + workflow + "/nodes/call-1/tables/2", ADA).status())
                .as("no third table").isEqualTo(404);
        assertThat(get("/api/sessions/" + id + "/workflows/" + workflow + "/nodes/call-1/tables/1", BOB).status())
                .as("Bob's list has one table — the failed item is not a place of his").isEqualTo(404);
        assertThat(get(tablePath(id, workflow), EVE).status())
                .as("not a participant").isEqualTo(404);
    }

    // ===== 도우미 =====

    private static JsonNode toolCallIn(JsonNode entries) {
        JsonNode call = null;
        for (JsonNode e : entries) {
            if ("toolCall".equals(e.path("type").asText())) {
                call = e;
            }
        }
        return call;
    }

    private static String tablePath(String id, String workflow) {
        return "/api/sessions/" + id + "/workflows/" + workflow + "/nodes/call-1/tables/0";
    }
}
