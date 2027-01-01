package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.identity.TestPeople;

/**
 * invariant — a file reaches the screen the MCP way and as the person who asks for it: a read-only tool the data server
 * marks for the app, whatever its name, is called with that person's own freshly minted token, it hands out a
 * resource_link, and the relay reads that resource on the same
 * quvi with the same person's token — never a QUVI sign-in link, never a side channel. A resource quvi made for
 * one person is not read with another's token. An answer item is named only by its place on the screen (the Workflow,
 * the tool call and the table's place there); quvi-data's coordinate is read from that place, and a place the caller
 * cannot see, or a person outside the session, never reaches quvi-data. Nothing of the file is kept by the relay.
 */
class ScreenFileRelayTest extends QuviDataSessionTestBase {

    private static final String QUVI_WORKFLOW = "wf-quvi-7";
    private static final byte[] FILE = "﻿region,sales\nEast,1\n".getBytes(StandardCharsets.UTF_8);

    @BeforeEach
    void answerWithATable() {
        adapter.toolCall = new Entry.ToolCall("call-1", "AskData", Map.of("question", "sales by region"), "completed",
                "{\"workflowId\":\"" + QUVI_WORKFLOW + "\"}", Instant.now(), Instant.now(), null, null, null,
                List.of(new Entry.ResultTable(QUVI_WORKFLOW, 3, List.of("region", "sales"), 1, false, null, null,
                        false, null, "SELECT region, sales FROM orders", null, null, null, null,
                        Map.of("csv", "https://quvi.example/files/rows/t0"))));
    }

    @AfterEach
    void noTableAfterThis() {
        adapter.toolCall = null;
    }

    // quvi-data 의 모양 — 내용은 resource_link 하나, 같은 것을 성공 봉투로 structuredContent 에. 주소는 부른 사람에게 묶인다.
    private static Map<String, Object> linkFor(Call call) {
        String uri = "quvi-file://export/for-" + call.who();
        return Map.of("content", List.of(Map.of("type", "resource_link", "uri", uri, "name", "orders.csv",
                        "mimeType", "text/csv")),
                "structuredContent", Map.of("success", true, "data", Map.of("uri", uri, "name", "orders.csv",
                        "mimeType", "text/csv")),
                "isError", false);
    }

    // quvi 처럼 그 주소를 받은 사람의 토큰으로만 읽힌다.
    private static Map<String, Object> fileFor(Read read) {
        if (!read.uri().equals("quvi-file://export/for-" + read.who())) {
            return null;
        }
        return Map.of("contents", List.of(Map.of("uri", read.uri(), "mimeType", "text/csv; charset=UTF-8",
                "blob", Base64.getEncoder().encodeToString(FILE),
                "_meta", Map.of("com.daquv.quvi/fileName", "orders_first100000.csv"))));
    }

    private static String file(String id, String tool) {
        return "/api/sessions/" + id + "/screen/" + tool + "/file";
    }

    @Test
    void theFileIsTheResourceReadWithTheCallersOwnToken_andNothingIsKept() throws Exception {
        String id = sessionWithBob();
        int nodes = jdbc.queryForObject("SELECT COUNT(*) FROM quring_node", Integer.class);
        int texts = jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store", Integer.class);
        QUVI_DATA.answer = ScreenFileRelayTest::linkFor;
        QUVI_DATA.resource = ScreenFileRelayTest::fileFor;

        FileReply adas = postForFile(file(id, "ExportQuery"), ADA,
                "{\"arguments\":{\"sql\":\"SELECT region, sales FROM Orders\",\"format\":\"csv\"}}");
        FileReply bobs = postForFile(file(id, "ExportQuery"), BOB, "{\"arguments\":{\"sql\":\"SELECT 1\"}}");

        assertThat(adas.status()).isEqualTo(200);
        assertThat(adas.bytes()).isEqualTo(FILE);
        assertThat(adas.header("Content-Type")).startsWith("text/csv");
        assertThat(adas.header("Content-Disposition")).startsWith("attachment").contains("orders_first100000.csv");
        assertThat(adas.header("Cache-Control")).isEqualTo("no-store");
        assertThat(bobs.status()).isEqualTo(200);
        assertThat(QUVI_DATA.calls).extracting(Call::token).containsExactly(TestPeople.MINTED + "ada",
                TestPeople.MINTED + "bob");
        assertThat(QUVI_DATA.calls.get(0).arguments().toString())
                .isEqualTo("{\"sql\":\"SELECT region, sales FROM Orders\",\"format\":\"csv\"}");
        assertThat(QUVI_DATA.reads).extracting(Read::token, Read::uri).containsExactly(
                tuple(TestPeople.MINTED + "ada", "quvi-file://export/for-ada"),
                tuple(TestPeople.MINTED + "bob", "quvi-file://export/for-bob"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_node", Integer.class)).isEqualTo(nodes);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store", Integer.class)).isEqualTo(texts);
        List<String> lines = jdbc.queryForList("SELECT actor || ':' || target || ':' || reason FROM quring_audit_log"
                + " WHERE verb = 'TOOL_RESULT'", String.class);
        assertThat(lines).containsExactlyInAnyOrder("ada:ExportQuery:OK", "ada:resource:OK", "bob:ExportQuery:OK",
                "bob:resource:OK");
    }

    @Test
    void aResourceMadeForOnePersonIsNotReadWithAnothersToken() throws Exception {
        String id = sessionWithBob();
        // 남의 주소를 내준 quvi — 읽기는 그래도 부른 사람의 토큰으로 가고, 그 토큰에는 열리지 않는다.
        QUVI_DATA.answer = call -> linkFor(new Call(TestPeople.MINTED + "ada", call.tool(), call.arguments(),
                call.inputResponses(), call.requestState(), call.requestId()));
        QUVI_DATA.resource = ScreenFileRelayTest::fileFor;

        FileReply bobs = postForFile(file(id, "ExportQuery"), BOB, "{\"arguments\":{\"sql\":\"SELECT 1\"}}");

        assertThat(bobs.status()).isEqualTo(404);
        assertThat(bobs.json().path("code").asText()).isEqualTo("data.notFound");
        assertThat(QUVI_DATA.reads).extracting(Read::token).containsExactly(TestPeople.MINTED + "bob");
    }

    @Test
    void anAnswerItemIsNamedByItsPlace_andQuviGetsTheStoredCoordinate() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = ScreenFileRelayTest::linkFor;
        QUVI_DATA.resource = ScreenFileRelayTest::fileFor;
        String body = "{\"arguments\":{\"node\":\"call-1\",\"table\":0,\"format\":\"xlsx\"},\"workflowId\":\"" + workflow
                + "\"}";

        FileReply adas = postForFile(file(id, "ExportAnswerItem"), ADA, body);

        assertThat(adas.status()).isEqualTo(200);
        assertThat(adas.bytes()).isEqualTo(FILE);
        assertThat(QUVI_DATA.calls).hasSize(1);
        assertThat(QUVI_DATA.calls.get(0).tool()).isEqualTo("ExportAnswerItem");
        assertThat(QUVI_DATA.calls.get(0).arguments().toString())
                .isEqualTo("{\"workflowId\":\"" + QUVI_WORKFLOW + "\",\"index\":3,\"format\":\"xlsx\"}");
    }

    @Test
    void aPlaceTheCallerCannotSee_aPersonOutside_andAScreenGivenCoordinate_neverReachQuvi() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = ScreenFileRelayTest::linkFor;
        QUVI_DATA.resource = ScreenFileRelayTest::fileFor;
        String body = "{\"arguments\":{\"node\":\"call-1\",\"table\":0},\"workflowId\":\"" + workflow + "\"}";

        FileReply bobs = postForFile(file(id, "ExportAnswerItem"), BOB, body);
        assertThat(bobs.status()).as("not shared with Bob: as if there were no table").isEqualTo(404);
        assertThat(bobs.json().path("code").asText()).isEqualTo("table.notFound");

        FileReply eves = postForFile(file(id, "ExportAnswerItem"), EVE, body);
        assertThat(eves.status()).isEqualTo(404);
        assertThat(eves.json().path("code").asText()).isEqualTo("session.notFound");

        FileReply past = postForFile(file(id, "ExportAnswerItem"), ADA, "{\"arguments\":{\"node\":\"call-1\",\"table\":5},"
                + "\"workflowId\":\"" + workflow + "\"}");
        assertThat(past.status()).isEqualTo(404);

        FileReply coordinate = postForFile(file(id, "ExportAnswerItem"), ADA, "{\"arguments\":{\"workflowId\":\""
                + QUVI_WORKFLOW + "\",\"index\":3},\"workflowId\":\"" + workflow + "\"}");
        assertThat(coordinate.status()).as("quvi's coordinate is not the screen's to give").isEqualTo(400);
        assertThat(coordinate.json().path("code").asText()).isEqualTo("request.invalid");

        assertThat(QUVI_DATA.calls).isEmpty();
        assertThat(QUVI_DATA.reads).isEmpty();
    }

    @Test
    void anyReadOnlyToolTheServerMarksForTheAppHandsOutAFileByItsResourceLink() throws Exception {
        String id = sessionWithBob();
        Map<String, Object> source = FakeQuviData.object(Map.of("source", FakeQuviData.string()), List.of("source"));
        QUVI_DATA.listed = List.of(FakeQuviData.tool("DumpRows", List.of("app"), true, source, null),
                FakeQuviData.tool("DumpAndForget", List.of("app"), false, source, null));
        QUVI_DATA.answer = ScreenFileRelayTest::linkFor;
        QUVI_DATA.resource = ScreenFileRelayTest::fileFor;

        FileReply dumped = postForFile(file(id, "DumpRows"), BOB, "{\"arguments\":{\"source\":\"orders\"}}");
        assertThat(dumped.status()).isEqualTo(200);
        assertThat(dumped.bytes()).isEqualTo(FILE);

        FileReply changing = postForFile(file(id, "DumpAndForget"), BOB, "{\"arguments\":{\"source\":\"orders\"}}");
        assertThat(changing.status()).as("a tool not marked read-only asks first, which a file cannot").isEqualTo(404);
        assertThat(QUVI_DATA.calls).extracting(Call::tool).containsExactly("DumpRows");
    }

    @Test
    void aRefusedRead_anAbsentTool_andAToolWithNoLinkAreToldApart() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = ScreenFileRelayTest::linkFor;
        QUVI_DATA.resource = read -> Map.of("error", Map.of("code", -32603,
                "message", "Access Rule 때문에 이 데이터를 조회할 수 없습니다."));

        FileReply refused = postForFile(file(id, "ExportQuery"), ADA, "{\"arguments\":{\"sql\":\"SELECT 1\"}}");
        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.json().path("code").asText()).isEqualTo("data.refused");
        assertThat(refused.json().path("message").asText()).isEqualTo("Access Rule 때문에 이 데이터를 조회할 수 없습니다.");

        QUVI_DATA.rpcErrors = Map.of("ExportQuery", Map.of("code", -32602, "message", "Unknown tool: ExportQuery"));
        FileReply absent = postForFile(file(id, "ExportQuery"), ADA, "{\"arguments\":{\"sql\":\"SELECT 1\"}}");
        assertThat(absent.status()).isEqualTo(404);
        assertThat(absent.json().path("code").asText()).isEqualTo("data.notFound");

        QUVI_DATA.rpcErrors = Map.of();
        QUVI_DATA.answer = call -> FakeQuviData.text("https://quvi.example/files/rows/t0");
        QUVI_DATA.reads.clear();
        FileReply linkText = postForFile(file(id, "ExportQuery"), ADA, "{\"arguments\":{\"sql\":\"SELECT 1\"}}");
        assertThat(linkText.status()).as("a link in text is not a file handed out the MCP way").isEqualTo(502);
        assertThat(QUVI_DATA.reads).isEmpty();
    }
}
