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
 * invariant — a Masking Release screen tool names a result only by its place on the screen (the turn, the tool call and
 * the table's position in the list the caller sees), and the relay sends quvi the result's own coordinate stored at
 * that place, under the caller's token. A coordinate the screen sends is not an argument; a place the caller cannot see
 * (an answer not shared with them, a failed item, a place past the list, a person outside the session) is not found and
 * quvi is never called; a request is asked of the caller like every screen write, and the question is answered for
 * the same place.
 */
class ReleaseRequestByTablePlaceTest extends QuviDataSessionTestBase {

    private static final String QUVI_WORKFLOW = "wf-quvi-7";

    @BeforeEach
    void answerWithATable() {
        adapter.toolCall = new Entry.ToolCall("call-1", "AskData", Map.of("question", "sales by region"), "completed",
                "{\"workflowId\":\"" + QUVI_WORKFLOW + "\"}", Instant.now(), Instant.now(), null, null, null,
                List.of(new Entry.ResultTable(QUVI_WORKFLOW, 0, null, null, false, null, null, false, null, null, null,
                                "SQL_ERROR: bad", null, null, null),
                        new Entry.ResultTable(QUVI_WORKFLOW, 3, List.of("region", "phone"), 2, false, null, null,
                                false, null, "SELECT region, phone FROM customers", null, null, null, null, null)));
    }

    private static String screen(String id, String tool) {
        return "/api/sessions/" + id + "/screen/" + tool;
    }

    private static String body(String workflow, String arguments) {
        return "{\"workflowId\":\"" + workflow + "\",\"arguments\":" + arguments + "}";
    }

    @Test
    void theScreensPlaceBecomesTheStoredCoordinateUnderTheCallersToken() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = call -> FakeQuviData.json(Map.of("success", true, "data", Map.of("releasable", true)));

        // Ada sees the failed item too, so the table with rows is her second place; Bob, once shared, sees only it.
        Reply adas = post(screen(id, "GetReleaseForResult"), ADA, body(workflow, "{\"node\":\"call-1\",\"table\":1}"));

        assertThat(adas.status()).isEqualTo(200);
        assertThat(adas.body().path("result").path("releasable").asBoolean()).isTrue();
        assertThat(QUVI_DATA.calls).singleElement().satisfies(call -> {
            assertThat(call.tool()).isEqualTo("GetReleaseForResult");
            assertThat(call.token()).isEqualTo(TestPeople.MINTED + "ada");
            assertThat(call.arguments().path("workflowId").asText()).isEqualTo(QUVI_WORKFLOW);
            assertThat(call.arguments().path("index").asInt()).isEqualTo(3);
            assertThat(call.arguments().has("node")).isFalse();
            assertThat(call.arguments().has("table")).isFalse();
        });

        post("/api/sessions/" + id + "/workflows/" + workflow + "/share", ADA);
        QUVI_DATA.calls.clear();
        Reply bobs = post(screen(id, "GetReleaseForResult"), BOB, body(workflow, "{\"node\":\"call-1\",\"table\":0}"));

        assertThat(bobs.status()).isEqualTo(200);
        assertThat(QUVI_DATA.calls).singleElement().satisfies(call -> {
            assertThat(call.token()).as("whoever asks is asked about").isEqualTo(TestPeople.MINTED + "bob");
            assertThat(call.arguments().path("index").asInt()).isEqualTo(3);
        });
    }

    @Test
    void aPlaceTheCallerCannotSeeIsNotFoundWithoutCallingQuvi() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        QUVI_DATA.calls.clear();

        Reply notShared = post(screen(id, "GetReleaseForResult"), BOB, body(workflow, "{\"node\":\"call-1\",\"table\":0}"));
        assertThat(notShared.status()).isEqualTo(404);
        assertThat(notShared.body().path("code").asText()).isEqualTo("table.notFound");
        Reply failedItem = post(screen(id, "GetReleaseForResult"), ADA, body(workflow, "{\"node\":\"call-1\",\"table\":0}"));
        assertThat(failedItem.status()).isEqualTo(404);
        Reply past = post(screen(id, "GetReleaseForResult"), ADA, body(workflow, "{\"node\":\"call-1\",\"table\":2}"));
        assertThat(past.status()).isEqualTo(404);
        Reply otherNode = post(screen(id, "GetReleaseForResult"), ADA, body(workflow, "{\"node\":\"call-9\",\"table\":1}"));
        assertThat(otherNode.status()).isEqualTo(404);
        Reply outsider = post(screen(id, "GetReleaseForResult"), EVE, body(workflow, "{\"node\":\"call-1\",\"table\":1}"));
        assertThat(outsider.status()).isEqualTo(404);
        Reply request = post(screen(id, "RequestRelease"), BOB,
                body(workflow, "{\"node\":\"call-1\",\"table\":0,\"reason\":\"audit\",\"days\":7}"));
        assertThat(request.status()).isEqualTo(404);
        assertThat(request.body().path("code").asText()).isEqualTo("table.notFound");

        assertThat(QUVI_DATA.calls).isEmpty();
    }

    @Test
    void aCoordinateFromTheScreenIsNotAnArgument() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        QUVI_DATA.calls.clear();

        Reply quviCoordinate = post(screen(id, "GetReleaseForResult"), ADA,
                body(workflow, "{\"workflowId\":\"" + QUVI_WORKFLOW + "\",\"index\":3}"));
        assertThat(quviCoordinate.status()).isEqualTo(400);
        assertThat(quviCoordinate.body().path("code").asText()).isEqualTo("request.invalid");
        Reply both = post(screen(id, "GetReleaseForResult"), ADA,
                body(workflow, "{\"node\":\"call-1\",\"table\":1,\"index\":0}"));
        assertThat(both.status()).isEqualTo(400);
        Reply noTurn = post(screen(id, "GetReleaseForResult"), ADA, "{\"arguments\":{\"node\":\"call-1\",\"table\":1}}");
        assertThat(noTurn.status()).isEqualTo(400);

        assertThat(QUVI_DATA.calls).isEmpty();
    }

    @Test
    void aRequestIsAskedOfTheCallerAndAnsweredForTheSamePlace() throws Exception {
        String id = sessionWithBob();
        String workflow = answeredBy(id, ADA);
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = call -> {
            if (call.inputResponses().isMissingNode()) {
                Map<String, Object> schema = Map.of("type", "object", "required", List.of("choice"), "properties",
                        Map.of("choice", Map.of("type", "string", "enum", List.of("approve", "decline"))));
                return Map.of("resultType", "input_required", "requestState", "qd1.release",
                        "inputRequests", Map.of("decision", Map.of("method", "elicitation/create",
                                "params", Map.of("mode", "form", "message", "Ask to see the masked values?",
                                        "requestedSchema", schema))));
            }
            return FakeQuviData.json(Map.of("success", true, "data", Map.of("id", 5, "state", "PENDING")));
        };
        String arguments = "{\"node\":\"call-1\",\"table\":1,\"reason\":\"audit\",\"days\":7}";

        Reply asked = post(screen(id, "RequestRelease"), ADA, body(workflow, arguments));

        assertThat(asked.status()).isEqualTo(200);
        JsonNode pending = asked.body().path("pending");
        assertThat(pending.path("message").asText()).isEqualTo("Ask to see the masked values?");
        assertThat(QUVI_DATA.calls).singleElement().satisfies(call -> {
            assertThat(call.arguments().path("workflowId").asText()).isEqualTo(QUVI_WORKFLOW);
            assertThat(call.arguments().path("index").asInt()).isEqualTo(3);
            assertThat(call.arguments().path("reason").asText()).isEqualTo("audit");
        });

        String answer = "{\"workflowId\":\"" + workflow + "\",\"arguments\":" + arguments + ",\"token\":\""
                + pending.path("token").asText() + "\",\"state\":\"" + pending.path("state").asText()
                + "\",\"action\":\"accept\",\"content\":{\"choice\":\"approve\"}}";
        Reply otherPlace = post(screen(id, "RequestRelease") + "/answer", ADA,
                answer.replace("\"table\":1", "\"table\":0"));
        assertThat(otherPlace.status()).as("a failed item is no place to request for").isEqualTo(404);

        Reply done = post(screen(id, "RequestRelease") + "/answer", ADA, answer);

        assertThat(done.status()).isEqualTo(200);
        assertThat(done.body().path("result").path("state").asText()).isEqualTo("PENDING");
        assertThat(QUVI_DATA.calls).hasSize(2);
        assertThat(QUVI_DATA.calls.get(1).token()).isEqualTo(TestPeople.MINTED + "ada");
        assertThat(QUVI_DATA.calls.get(1).arguments().path("index").asInt()).isEqualTo(3);
        assertThat(QUVI_DATA.calls.get(1).requestState()).isEqualTo("qd1.release");
    }
}
