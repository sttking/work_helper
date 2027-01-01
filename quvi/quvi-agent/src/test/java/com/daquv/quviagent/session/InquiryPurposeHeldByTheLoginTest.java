package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.identity.InquiryPurposeHolds;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — the inquiry purpose a login holds is only one quvi confirmed: a choice is held only when the data server's
 * purpose-choice tool (found by the role the server marks it with, never by its name) ran on the person's approving answer, by the browser login that asked, and never from what the
 * screen sent. A decline, a call without the person's own live login, or another person's login holds nothing (and
 * without a login quvi is not even asked). Where the Universe asks once per login and forbids a change, a login that
 * holds a purpose quvi still admits cannot choose again. The screen reads the held purpose beside the Universe's settings,
 * and a purpose quvi would no longer admit is dropped there. A run quvi refuses for want of a purpose reaches the screen
 * as that refusal. A statement the person runs from the screen carries the held purpose, and uses up one chosen for a
 * single inquiry; a file whose tool takes a purpose does the same. A server whose tools merely carry the names quvi-data uses, without the role mark, is not treated as the
 * purpose tools.
 */
class InquiryPurposeHeldByTheLoginTest extends QuviDataSessionTestBase {

    private static final String CHOOSE = "/screen/" + FakeQuviData.PURPOSE_CHOICE;
    private static final String POLICY = "/screen/" + FakeQuviData.PURPOSE_POLICY;

    @Autowired
    private InquiryPurposeHolds holds;
    @Autowired
    private LoginSessions logins;

    private boolean allowChange = true;
    private String timing = "AT_LOGIN";
    private boolean refuseSql;

    @BeforeEach
    void quviWithPurposes() {
        holds.forget("ada");
        holds.forget("bob");
        QUVI_DATA.answer = call -> {
            if (call.tool().equals(FakeQuviData.PURPOSE_POLICY)) {
                return FakeQuviData.json(Map.of("success", true, "data", Map.of("enabled", true,
                        "allowChange", allowChange, "attributeName", "inquiryPurpose", "timing", timing,
                        "countOutputs", false, "options", List.of(Map.of("code", "ANALYSIS", "name", "Analysis",
                                "reason", "OPTIONAL")))));
            }
            if (call.tool().equals(FakeQuviData.PURPOSE_CHOICE)) {
                return call.inputResponses().isMissingNode() ? asked()
                        : "approve".equals(call.inputResponses().path("decision").path("content").path("choice")
                                .asText())
                        ? FakeQuviData.json(Map.of("success", true, "data", Map.of("id", 3, "code", "ANALYSIS",
                                "name", "Analysis", "reason", "month-end", "attributeName", "inquiryPurpose",
                                "reasonAttributeName", "inquiryPurposeReason", "chosenAt", "2026-12-16T09:00:00",
                                "timing", timing)))
                        : FakeQuviData.json(Map.of("decision", "decline", "result", "Nothing was written."));
            }
            return "ExecuteSql".equals(call.tool()) ? refuseSql ? purposeRequired()
                    : FakeQuviData.json(Map.of("columns", List.of("n"), "rows", List.of(List.of(1)), "rowCount", 1))
                    : FakeQuviData.error("not on this fake");
        };
    }

    @AfterEach
    void forget() {
        holds.forget("ada");
        holds.forget("bob");
    }

    private static Map<String, Object> asked() {
        Map<String, Object> schema = Map.of("type", "object", "required", List.of("choice"), "properties",
                Map.of("choice", Map.of("type", "string", "enum", List.of("approve", "decline"))));
        return Map.of("resultType", "input_required", "requestState", "qd1.purpose",
                "inputRequests", Map.of("decision", Map.of("method", "elicitation/create",
                        "params", Map.of("mode", "form", "message", "Make your inquiries for 'Analysis'?",
                                "requestedSchema", schema))));
    }

    // quvi 가 목적 없이 받지 않은 ExecuteSql — 화면 도구를 켠 배포의 모양.
    private static Map<String, Object> purposeRequired() {
        return Map.of("isError", true, "content", List.of(Map.of("type", "text",
                "text", "Choose an inquiry purpose before you ask.")),
                "structuredContent", Map.of("errorCode", "INQUIRY_PURPOSE_REQUIRED"));
    }

    private Reply choose(String id, String cookie, String choice) throws Exception {
        String args = "{\"code\":\"ANALYSIS\",\"reason\":\"month-end\"}";
        JsonNode pending = post("/api/sessions/" + id + CHOOSE, ADA, "{\"arguments\":" + args + "}", cookie).body()
                .path("pending");
        ObjectNode answer = (ObjectNode) JsonMappers.DEFAULT.readTree(
                "{\"arguments\":" + args + "}");
        answer.put("token", pending.path("token").asText()).put("state", pending.path("state").asText())
                .put("action", "accept").putObject("content").put("choice", choice);
        return post("/api/sessions/" + id + CHOOSE + "/answer", ADA, answer.toString(), cookie);
    }

    @Test
    void aConfirmedChoiceIsHeldByTheLoginThatAskedAndShownBesideTheSettings() throws Exception {
        String id = sessionWithBob();
        String cookie = logins.open("ada");

        Reply chosen = choose(id, cookie, "approve");

        assertThat(chosen.status()).isEqualTo(200);
        assertThat(chosen.body().path("result").path("code").asText()).isEqualTo("ANALYSIS");
        assertThat(chosen.body().path("result").path("oneShot").asBoolean()).isFalse();
        assertThat(holds.current("ada")).hasValueSatisfying(h -> {
            assertThat(h.code()).isEqualTo("ANALYSIS");
            assertThat(h.attributeName()).isEqualTo("inquiryPurpose");
            assertThat(logins.liveSessionOf(cookie, "ada")).contains(h.loginSessionId());
        });
        assertThat(holds.current("bob")).isEmpty();

        JsonNode policy = post("/api/sessions/" + id + POLICY, ADA, "{}").body().path("result");
        assertThat(policy.path("current").path("name").asText()).isEqualTo("Analysis");
        assertThat(policy.has("attributeName")).as("the screen reads what web_quvi's screen read").isFalse();
    }

    @Test
    void aDeclineACallWithoutTheCallersOwnLoginOrAnotherPersonsLoginHoldsNothing() throws Exception {
        String id = sessionWithBob();
        String adas = logins.open("ada");

        assertThat(choose(id, adas, "decline").status()).isEqualTo(200);
        assertThat(holds.current("ada")).isEmpty();

        QUVI_DATA.calls.clear();
        Reply noLogin = post("/api/sessions/" + id + CHOOSE, ADA, "{\"arguments\":{\"code\":\"ANALYSIS\"}}");
        assertThat(noLogin.status()).isEqualTo(409);
        assertThat(noLogin.body().path("code").asText()).isEqualTo("inquiryPurpose.noLogin");
        Reply bobsLogin = post("/api/sessions/" + id + CHOOSE, ADA, "{\"arguments\":{\"code\":\"ANALYSIS\"}}",
                logins.open("bob"));
        assertThat(bobsLogin.status()).isEqualTo(409);
        Reply forged = post("/api/sessions/" + id + CHOOSE, ADA, "{\"arguments\":{\"code\":\"ANALYSIS\"}}",
                adas + "x");
        assertThat(forged.status()).isEqualTo(409);
        assertThat(QUVI_DATA.calls).isEmpty();
        assertThat(holds.current("ada")).isEmpty();
    }

    @Test
    void aLoginThatHoldsAnAdmittedPurposeCannotChooseAgainWhereTheUniverseForbidsIt() throws Exception {
        String id = sessionWithBob();
        String cookie = logins.open("ada");
        choose(id, cookie, "approve");
        allowChange = false;

        Reply again = post("/api/sessions/" + id + CHOOSE, ADA, "{\"arguments\":{\"code\":\"ANALYSIS\"}}", cookie);

        assertThat(again.status()).isEqualTo(409);
        assertThat(again.body().path("code").asText()).isEqualTo("inquiryPurpose.alreadyChosen");
    }

    @Test
    void aPurposeQuviWouldNoLongerAdmitIsDroppedWhenTheSettingsAreRead() throws Exception {
        String id = sessionWithBob();
        choose(id, logins.open("ada"), "approve");
        timing = "AT_EACH_INQUIRY";

        JsonNode policy = post("/api/sessions/" + id + POLICY, ADA, "{}").body().path("result");

        assertThat(policy.path("current").isNull()).isTrue();
        assertThat(holds.current("ada")).isEmpty();
    }

    @Test
    void aNewLoginOfThePersonStartsWithNothingHeld() throws Exception {
        String id = sessionWithBob();
        choose(id, logins.open("ada"), "approve");

        logins.open("ada");

        assertThat(holds.current("ada")).isEmpty();
    }

    @Test
    void toolsNamedLikeQuviDatasButWithoutTheRoleMarkAreNotThePurposeTools() throws Exception {
        String id = sessionWithBob();
        List<Map<String, Object>> unmarked = new ArrayList<>(FakeQuviData.CATALOG);
        unmarked.removeIf(t -> List.of(FakeQuviData.PURPOSE_POLICY, FakeQuviData.PURPOSE_CHOICE)
                .contains(t.get("name")));
        unmarked.add(FakeQuviData.tool("GetInquiryPurpose", List.of("app"), true,
                FakeQuviData.object(Map.of(), List.of()), null));
        unmarked.add(FakeQuviData.tool("ChooseInquiryPurpose", List.of("app"), false,
                FakeQuviData.object(Map.of("code", FakeQuviData.string()), List.of("code")), null));
        QUVI_DATA.listed = unmarked;
        QUVI_DATA.answer = call -> "GetInquiryPurpose".equals(call.tool())
                ? FakeQuviData.json(Map.of("success", true, "data", Map.of("enabled", true, "attributeName",
                        "inquiryPurpose", "timing", "AT_LOGIN", "options", List.of())))
                : "ChooseInquiryPurpose".equals(call.tool()) && call.inputResponses().isMissingNode() ? asked()
                : FakeQuviData.json(Map.of("success", true, "data", Map.of("code", "ANALYSIS", "name", "Analysis",
                        "attributeName", "inquiryPurpose", "timing", "AT_LOGIN")));
        String cookie = logins.open("ada");

        JsonNode read = post("/api/sessions/" + id + "/screen/GetInquiryPurpose", ADA, "{}").body().path("result");
        assertThat(read.path("attributeName").asText()).as("the settings come through as the server sent them, not as the "
                + "screen's view of them").isEqualTo("inquiryPurpose");
        assertThat(read.has("current")).isFalse();

        String args = "{\"code\":\"ANALYSIS\"}";
        JsonNode pending = post("/api/sessions/" + id + "/screen/ChooseInquiryPurpose", ADA,
                "{\"arguments\":" + args + "}", cookie).body().path("pending");
        ObjectNode answer = (ObjectNode) JsonMappers.DEFAULT.readTree("{\"arguments\":" + args + "}");
        answer.put("token", pending.path("token").asText()).put("state", pending.path("state").asText())
                .put("action", "accept").putObject("content").put("choice", "approve");
        Reply chosen = post("/api/sessions/" + id + "/screen/ChooseInquiryPurpose/answer", ADA, answer.toString(),
                cookie);

        assertThat(chosen.status()).isEqualTo(200);
        assertThat(holds.current("ada")).as("no role, so no choice is held on the login").isEmpty();
    }

    private void executeSqlTakesAPurpose() {
        List<Map<String, Object>> listed = new ArrayList<>(FakeQuviData.CATALOG);
        listed.removeIf(t -> "ExecuteSql".equals(t.get("name")));
        listed.add(FakeQuviData.tool("ExecuteSql", List.of("model", "app"), false, FakeQuviData.object(Map.of(
                "sql", FakeQuviData.sql(), "cursor", FakeQuviData.string(), "inquiryPurpose", Map.of("type", "object")),
                List.of()), null));
        QUVI_DATA.listed = listed;
    }

    private JsonNode purposeOfRun(String id) throws Exception {
        QUVI_DATA.calls.clear();
        assertThat(post("/api/sessions/" + id + "/data/ExecuteSql", ADA, "{\"sql\":\"SELECT 1\"}").status()).isEqualTo(200);
        return QUVI_DATA.calls.stream().filter(c -> "ExecuteSql".equals(c.tool())).findFirst().orElseThrow()
                .arguments().path("inquiryPurpose");
    }

    @Test
    void everyRunFromTheScreenCarriesThePurposeHeldForTheLogin() throws Exception {
        executeSqlTakesAPurpose();
        String id = sessionWithBob();
        choose(id, logins.open("ada"), "approve");

        for (int run = 0; run < 2; run++) {
            JsonNode carried = purposeOfRun(id);
            assertThat(carried.path("code").asText()).isEqualTo("ANALYSIS");
            assertThat(carried.path("reason").asText()).isEqualTo("month-end");
        }
    }

    @Test
    void aRunFromTheScreenUsesUpThePurposeChosenForOneInquiry() throws Exception {
        executeSqlTakesAPurpose();
        timing = "AT_EACH_INQUIRY";
        String id = sessionWithBob();
        choose(id, logins.open("ada"), "approve");

        assertThat(purposeOfRun(id).path("code").asText()).isEqualTo("ANALYSIS");
        assertThat(holds.current("ada")).as("nothing is left for the agent's next call").isEmpty();
        assertThat(purposeOfRun(id).isMissingNode()).isTrue();
    }

    @Test
    void aFileFromAToolThatTakesAPurposeCarriesTheHeldOneAndUsesItUp() throws Exception {
        List<Map<String, Object>> listed = new ArrayList<>(FakeQuviData.CATALOG);
        for (String tool : List.of("DumpCounted", "DumpPlain")) {
            Map<String, Object> properties = "DumpCounted".equals(tool)
                    ? Map.of("source", FakeQuviData.string(), "inquiryPurpose", Map.of("type", "object"))
                    : Map.of("source", FakeQuviData.string());
            listed.add(FakeQuviData.tool(tool, List.of("app"), true, FakeQuviData.object(properties, List.of()), null));
        }
        QUVI_DATA.listed = listed;
        timing = "AT_EACH_INQUIRY";
        String id = sessionWithBob();
        choose(id, logins.open("ada"), "approve");
        QUVI_DATA.answer = call -> Map.of("content", List.of(Map.of("type", "resource_link",
                "uri", "quvi-file://export/x", "name", "a.csv", "mimeType", "text/csv")), "isError", false);
        QUVI_DATA.resource = read -> Map.of("contents", List.of(Map.of("uri", read.uri(), "mimeType", "text/csv",
                "blob", "YQ==")));

        assertThat(purposeOfFile(id, "DumpPlain").isMissingNode()).isTrue();
        assertThat(holds.current("ada")).as("a tool that takes no purpose leaves it for the inquiry").isPresent();
        JsonNode carried = purposeOfFile(id, "DumpCounted");
        assertThat(carried.path("code").asText()).isEqualTo("ANALYSIS");
        assertThat(carried.path("reason").asText()).isEqualTo("month-end");
        assertThat(holds.current("ada")).isEmpty();
    }

    private JsonNode purposeOfFile(String id, String tool) throws Exception {
        QUVI_DATA.calls.clear();
        assertThat(postForFile("/api/sessions/" + id + "/screen/" + tool + "/file", ADA,
                "{\"arguments\":{\"source\":\"orders\"}}").status()).isEqualTo(200);
        return QUVI_DATA.calls.get(0).arguments().path("inquiryPurpose");
    }

    @Test
    void aRunRefusedForWantOfAPurposeReachesTheScreenAsSuch() throws Exception {
        String id = sessionWithBob();
        timing = "AT_EACH_INQUIRY";
        choose(id, logins.open("ada"), "approve");

        Reply ran = post("/api/sessions/" + id + "/data/ExecuteSql", ADA, "{\"sql\":\"SELECT 1\"}");
        assertThat(ran.status()).isEqualTo(200);

        refuseSql = true;
        Reply refused = post("/api/sessions/" + id + "/data/ExecuteSql", ADA, "{\"sql\":\"SELECT 1\"}");

        assertThat(refused.status()).isEqualTo(403);
        assertThat(refused.body().path("code").asText()).isEqualTo("inquiryPurpose.required");
        assertThat(refused.body().path("message").asText()).isEqualTo("Choose an inquiry purpose before you ask.");
    }
}
