package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — a screen tool that writes is asked of the person who called it, and only that person's answer reaches
 * quvi: the call returns quvi-data's question as it was written, nothing is written until the caller answers, the
 * answer goes to quvi-data with that question's state under the caller's own token, and a decline reaches quvi-data as a
 * decline. Another participant's answer to it, an answer for other arguments and a token the relay did not issue never
 * reach quvi-data; a person outside the session is not found. Every question and answer is an Audit Log line under the
 * person who asked or answered, named by the question's id, and nothing of either is kept in the text store.
 *
 * <p>A server not registered as asking before its writes is not called at all until the caller has approved quring's own
 * question, and one approval makes one call.
 *
 * <p>The question, the answer and both sends are one call: they carry one Call ID.
 *
 * Rule: AGH-I40, AU-C16
 */
class ScreenToolWriteRelayTest extends QuviDataSessionTestBase {

    private static final String TOOL = "DeleteSavedSql";
    private static final String ARGS = "{\"id\":31}";

    /** quvi-data 가 소진한 물음 — 받아들인 답이 그 상태를 한 번 쓴다. */
    private final Set<String> used = ConcurrentHashMap.newKeySet();

    // quvi-data 의 실제 모양 — 첫 호출은 form 으로 묻고, 답을 실은 호출은 그 답대로 끝난다.
    private Map<String, Object> deleting(Call call) {
        if (call.inputResponses().isMissingNode()) {
            Map<String, Object> choice = Map.of("type", "string", "title", "Decision",
                    "enum", List.of("approve", "decline"), "default", "decline");
            Map<String, Object> schema = Map.of("type", "object", "required", List.of("choice"), "properties",
                    Map.of("choice", choice, "text", Map.of("type", "string", "title", "Reason (if you decline)")));
            return Map.of("resultType", "input_required", "requestState", "qd1.asked-of-" + call.who(),
                    "inputRequests", Map.of("decision", Map.of("method", "elicitation/create",
                            "params", Map.of("mode", "form", "message", "Delete 'Monthly sales'?",
                                    "requestedSchema", schema))));
        }
        JsonNode response = call.inputResponses().path("decision");
        if (!"accept".equals(response.path("action").asText())) {
            return FakeQuviData.text("The person did not decide (" + response.path("action").asText() + "). Nothing was written.");
        }
        if (!used.add(call.requestState())) {
            return FakeQuviData.error("This requestState was already answered — call the tool again to ask the person again.");
        }
        if (!"approve".equals(response.path("content").path("choice").asText())) {
            return FakeQuviData.json(Map.of("decidedBy", call.who(), "decision", "decline",
                    "result", "Nothing was written — the person declined."));
        }
        return FakeQuviData.json(Map.of("success", true, "data", Map.of("id", 31, "deleted", true, "by", call.who())));
    }

    private String screen(String id) {
        return "/api/sessions/" + id + "/screen/" + TOOL;
    }

    private String answer(String id) {
        return screen(id) + "/answer";
    }

    private static String answerBody(JsonNode pending, String arguments, String action, String content) {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        try {
            body.set("arguments", JsonMappers.DEFAULT.readTree(arguments));
            if (content != null) {
                body.set("content", JsonMappers.DEFAULT.readTree(content));
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        body.put("token", pending.path("token").asText());
        body.put("state", pending.path("state").asText());
        body.put("action", action);
        return body.toString();
    }

    private List<String> askLines() {
        return jdbc.queryForList("SELECT actor || ':' || verb || ':' || COALESCE(reason, '-') FROM quring_audit_log"
                + " WHERE verb LIKE 'CONFIRMATION_%' AND target = '" + TOOL + "' ORDER BY logged_at", String.class);
    }

    @Test
    void theCallerIsAskedAndOnlyTheirApprovalWritesAsThem() throws Exception {
        String id = sessionWithBob();
        int texts = jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store", Integer.class);
        QUVI_DATA.calls.clear();
        QUVI_DATA.answer = this::deleting;

        Reply asked = post(screen(id), ADA, "{\"arguments\":" + ARGS + "}");

        assertThat(asked.status()).isEqualTo(200);
        JsonNode pending = asked.body().path("pending");
        assertThat(asked.body().has("result")).isFalse();
        assertThat(pending.path("message").asText()).as("quvi's words, as written").isEqualTo("Delete 'Monthly sales'?");
        assertThat(pending.path("requestedSchema").path("properties").path("choice").path("enum"))
                .extracting(JsonNode::asText).containsExactly("approve", "decline");
        assertThat(pending.path("state").asText()).isEqualTo("qd1.asked-of-ada");
        assertThat(pending.path("expiresAt").asLong()).isGreaterThan(System.currentTimeMillis());
        assertThat(QUVI_DATA.calls).singleElement().satisfies(call -> {
            assertThat(call.token()).isEqualTo(TestPeople.MINTED + "ada");
            assertThat(call.inputResponses().isMissingNode()).isTrue();
        });

        Reply done = post(answer(id), ADA, answerBody(pending, ARGS, "accept", "{\"choice\":\"approve\"}"));

        assertThat(done.status()).isEqualTo(200);
        assertThat(done.body().path("result").path("deleted").asBoolean()).isTrue();
        assertThat(done.body().path("result").path("by").asText()).isEqualTo("ada");
        assertThat(QUVI_DATA.calls).hasSize(2);
        Call answered = QUVI_DATA.calls.get(1);
        assertThat(answered.token()).isEqualTo(TestPeople.MINTED + "ada");
        assertThat(answered.requestState()).isEqualTo("qd1.asked-of-ada");
        assertThat(answered.arguments().toString()).isEqualTo(ARGS);
        assertThat(answered.inputResponses().path("decision").path("content").path("choice").asText()).isEqualTo("approve");

        assertThat(askLines()).containsExactly("ada:CONFIRMATION_REQUESTED:-", "ada:CONFIRMATION_APPROVED:-");
        assertThat(jdbc.queryForList("SELECT DISTINCT confirmation_id FROM quring_audit_log WHERE verb LIKE"
                + " 'CONFIRMATION_%'", String.class)).containsExactly(pending.path("id").asText());
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_text_store", Integer.class)).isEqualTo(texts);
    }

    @Test
    void aServerNotRegisteredAsAskingIsCalledOnlyAfterTheCallerApproves() throws Exception {
        String id = sessionWithBob();
        jdbc.update("UPDATE quring_mcp_server SET asks_before_writes = 0");
        try {
            QUVI_DATA.answer = call -> FakeQuviData.json(Map.of("success", true, "data", Map.of("deleted", true)));
            QUVI_DATA.calls.clear();

            Reply asked = post(screen(id), ADA, "{\"arguments\":" + ARGS + "}");

            assertThat(asked.status()).isEqualTo(200);
            assertThat(asked.body().has("result")).isFalse();
            JsonNode pending = asked.body().path("pending");
            assertThat(pending.path("message").asText()).isEqualTo("DeleteSavedSql (quvi-data)\nid: 31");
            assertThat(QUVI_DATA.calls).as("nothing reaches the server before the answer").isEmpty();

            Reply bobs = post(answer(id), BOB, answerBody(pending, ARGS, "accept", "{\"choice\":\"approve\"}"));
            assertThat(bobs.status()).isEqualTo(404);
            Reply declined = post(answer(id), ADA, answerBody(pending, ARGS, "accept", "{\"choice\":\"decline\"}"));
            assertThat(declined.status()).isEqualTo(200);
            Reply afterDecline = post(answer(id), ADA, answerBody(pending, ARGS, "accept", "{\"choice\":\"approve\"}"));
            assertThat(afterDecline.status()).as("a decline uses the question up").isEqualTo(404);
            assertThat(QUVI_DATA.calls).isEmpty();

            JsonNode again = post(screen(id), ADA, "{\"arguments\":" + ARGS + "}").body().path("pending");
            Reply done = post(answer(id), ADA, answerBody(again, ARGS, "accept", "{\"choice\":\"approve\"}"));
            assertThat(done.status()).isEqualTo(200);
            assertThat(done.body().path("result").path("deleted").asBoolean()).isTrue();
            Reply twice = post(answer(id), ADA, answerBody(again, ARGS, "accept", "{\"choice\":\"approve\"}"));
            assertThat(twice.status()).isEqualTo(404);
            assertThat(QUVI_DATA.calls).singleElement().satisfies(call -> {
                assertThat(call.token()).isEqualTo(TestPeople.MINTED + "ada");
                assertThat(call.arguments().toString()).isEqualTo(ARGS);
                assertThat(call.inputResponses().isMissingNode()).isTrue();
            });

            QUVI_DATA.answer = call -> FakeQuviData.text("Deleted.");
            JsonNode plain = post(screen(id), ADA, "{\"arguments\":" + ARGS + "}").body().path("pending");
            Reply said = post(answer(id), ADA, answerBody(plain, ARGS, "accept", "{\"choice\":\"approve\"}"));
            assertThat(said.status()).as("a write that went through is not told as a failure").isEqualTo(200);
            assertThat(said.body().path("result").path("message").asText()).isEqualTo("Deleted.");

            // 등록과 달리 서버가 스스로 물으면 그 물음도 그대로 사람에게 간다.
            QUVI_DATA.answer = this::deleting;
            JsonNode own = post(screen(id), ADA, "{\"arguments\":" + ARGS + "}").body().path("pending");
            JsonNode servers = post(answer(id), ADA, answerBody(own, ARGS, "accept", "{\"choice\":\"approve\"}")).body()
                    .path("pending");
            assertThat(servers.path("message").asText()).isEqualTo("Delete 'Monthly sales'?");
            assertThat(post(answer(id), ADA, answerBody(servers, ARGS, "accept", "{\"choice\":\"approve\"}")).body()
                    .path("result").path("deleted").asBoolean()).isTrue();
        } finally {
            jdbc.update("UPDATE quring_mcp_server SET asks_before_writes = 1");
        }
    }

    @Test
    void onlyTheCallerAnswersTheirQuestion() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = this::deleting;
        JsonNode pending = post(screen(id), ADA, "{\"arguments\":" + ARGS + "}").body().path("pending");
        QUVI_DATA.calls.clear();

        Reply bobs = post(answer(id), BOB, answerBody(pending, ARGS, "accept", "{\"choice\":\"approve\"}"));
        assertThat(bobs.status()).isEqualTo(404);
        assertThat(bobs.body().path("code").asText()).isEqualTo("confirmation.notFound");

        Reply outsider = post(answer(id), EVE, answerBody(pending, ARGS, "accept", "{\"choice\":\"approve\"}"));
        assertThat(outsider.status()).isEqualTo(404);
        assertThat(outsider.body().path("code").asText()).isEqualTo("session.notFound");

        Reply otherCall = post(answer(id), ADA, answerBody(pending, "{\"id\":32}", "accept", "{\"choice\":\"approve\"}"));
        assertThat(otherCall.status()).isEqualTo(404);
        assertThat(otherCall.body().path("code").asText()).isEqualTo("confirmation.notFound");

        ObjectNode forged = (ObjectNode) JsonMappers.DEFAULT.readTree(answerBody(pending, ARGS, "accept",
                "{\"choice\":\"approve\"}"));
        forged.put("token", pending.path("token").asText() + "x");
        Reply forgedToken = post(answer(id), ADA, forged.toString());
        assertThat(forgedToken.status()).isEqualTo(404);

        ObjectNode otherState = forged.deepCopy().put("token", pending.path("token").asText())
                .put("state", "qd1.asked-of-bob");
        assertThat(post(answer(id), ADA, otherState.toString()).status()).isEqualTo(404);

        String otherSession = sessionWithBob();
        assertThat(post(answer(otherSession), ADA, answerBody(pending, ARGS, "accept", "{\"choice\":\"approve\"}"))
                .status()).as("a question belongs to the session it was asked in").isEqualTo(404);

        assertThat(QUVI_DATA.calls).isEmpty();
        assertThat(askLines()).contains("bob:CONFIRMATION_DENIED:NOT_OWNER");
    }

    @Test
    void aDeclineOrACancelReachesQuviAndWritesNothing() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = this::deleting;
        JsonNode pending = post(screen(id), ADA, "{\"arguments\":" + ARGS + "}").body().path("pending");
        QUVI_DATA.calls.clear();

        Reply cancelled = post(answer(id), ADA, answerBody(pending, ARGS, "cancel", null));
        Reply declined = post(answer(id), ADA, answerBody(pending, ARGS, "accept",
                "{\"choice\":\"decline\",\"text\":\"not this one\"}"));
        Reply approvedAfter = post(answer(id), ADA, answerBody(pending, ARGS, "accept", "{\"choice\":\"approve\"}"));

        assertThat(cancelled.status()).isEqualTo(200);
        assertThat(declined.status()).isEqualTo(200);
        assertThat(declined.body().path("result").path("decision").asText()).isEqualTo("decline");
        assertThat(approvedAfter.status()).as("a decline uses the question up at quvi").isEqualTo(403);
        assertThat(approvedAfter.body().path("code").asText()).isEqualTo("data.refused");
        assertThat(QUVI_DATA.calls).extracting(c -> c.inputResponses().path("decision").path("action").asText())
                .containsExactly("cancel", "accept", "accept");
        assertThat(QUVI_DATA.calls.get(1).inputResponses().path("decision").path("content").path("text").asText())
                .isEqualTo("not this one");
        assertThat(cancelled.body().path("result").path("message").asText()).contains("Nothing was written");
        assertThat(askLines()).contains("ada:CONFIRMATION_REJECTED:cancel", "ada:CONFIRMATION_REJECTED:decline");
    }

    @Test
    void theAnswerGoesUnderTheCallIdOfTheCallThatWasAsked() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = this::deleting;
        for (String action : List.of("accept", "decline")) {
            jdbc.update("DELETE FROM quring_audit_log");
            QUVI_DATA.calls.clear();
            used.clear();
            JsonNode pending = post(screen(id), ADA, "{\"arguments\":" + ARGS + "}").body().path("pending");
            post(answer(id), ADA, answerBody(pending, ARGS, action, "accept".equals(action) ? "{\"choice\":\"approve\"}" : null));

            assertThat(QUVI_DATA.calls).as(action).hasSize(2);
            String callId = QUVI_DATA.calls.get(0).requestId();
            assertThat(callId).isNotBlank();
            assertThat(QUVI_DATA.calls.get(1).requestId()).as(action).isEqualTo(callId);
            assertThat(jdbc.queryForList("SELECT call_id FROM quring_audit_log WHERE target = '" + TOOL + "'", String.class))
                    .as("asked, decided, and two lines for each send").hasSize(6).containsOnly(callId);
        }
    }

    @Test
    void anAnswerCarriesOnlyTheQuestionsFields() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = this::deleting;
        JsonNode pending = post(screen(id), ADA, "{\"arguments\":" + ARGS + "}").body().path("pending");
        QUVI_DATA.calls.clear();

        for (String content : List.of("{\"choice\":\"approve\",\"id\":99}", "{\"choice\":{\"x\":1}}", "[\"approve\"]")) {
            Reply reply = post(answer(id), ADA, answerBody(pending, ARGS, "accept", content));
            assertThat(reply.status()).as(content).isEqualTo(400);
            assertThat(reply.body().path("code").asText()).as(content).isEqualTo("request.invalid");
        }
        assertThat(QUVI_DATA.calls).isEmpty();
    }

    @Test
    void aReadingScreenToolIsNotAnsweredAndAWriteToolIsAnsweredOnlyByAnswer() throws Exception {
        String id = sessionWithBob();
        QUVI_DATA.answer = call -> FakeQuviData.json(Map.of("success", true, "data", Map.of("items", List.of(),
                "folders", Map.of("folders", List.of(), "assign", Map.of()), "mayShare", false)));

        Reply listed = post("/api/sessions/" + id + "/screen/ListSavedSql", ADA, "{\"arguments\":{}}");
        assertThat(listed.status()).isEqualTo(200);
        assertThat(listed.body().path("result").path("mayShare").asBoolean()).isFalse();

        Reply notAWrite = post("/api/sessions/" + id + "/screen/ListSavedSql/answer", ADA,
                "{\"arguments\":{},\"token\":\"t\",\"state\":\"s\",\"action\":\"accept\"}");
        assertThat(notAWrite.status()).isEqualTo(404);
        assertThat(notAWrite.body().path("code").asText()).isEqualTo("data.notFound");
    }
}
