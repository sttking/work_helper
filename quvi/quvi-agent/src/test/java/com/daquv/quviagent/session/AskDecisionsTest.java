package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quviagent.adapter.Answer;
import com.daquv.quviagent.askorder.Ask;
import com.daquv.quviagent.askorder.AskOrder;
import com.daquv.quviagent.askorder.AskOrderPermissions;
import com.daquv.quviagent.askorder.AskOrders;
import com.daquv.quviagent.askorder.AskText;
import com.daquv.quviagent.askorder.Asks;
import com.daquv.quviagent.askorder.WaitCounts;
import com.daquv.quviagent.identity.TestPeople;
import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — a decision asked by an Ask Order is made by the person asked: the server is called with that person's grant and
 * never the asker's, puts its own question to them, and judges their right itself. Nothing is written that they did not press.
 * Whom the server turns away is not waited for; a decision whose sending was cut off is not sent again, and the asker is told
 * that it is not known. The question and what the press sends are one call, under one Call ID.
 *
 * Rule: ASK-I6, ASK-I9, ASK-I12, ASK-I13, AU-C16
 */
class AskDecisionsTest extends QuviDataSessionTestBase {

    private static final String CLEO = "Bearer https://idp.example/realm|cleo";
    private static final String PICK = "PickDrawing";
    private static final AskOrder.Tool TOOL = new AskOrder.Tool("quvi-data", PICK);
    private static final Map<String, Object> ARGUMENTS = Map.of("screen", "orders");

    @Autowired
    private AskOrders orders;
    @Autowired
    private Asks asks;
    @Autowired
    private AskCards cards;

    private AskOrder order;
    private long id;

    @BeforeEach
    void ask() {
        clear();
        TestPermissions.grant(jdbc, "ada", AskOrderPermissions.ASK_ORDER_MANAGE);
        TestPermissions.account(jdbc, "cleo");
        QUVI_DATA.listed = List.of(FakeQuviData.tool(PICK, null, false,
                FakeQuviData.object(Map.of("screen", FakeQuviData.string()), List.of("screen")), null));
        QUVI_DATA.answer = AskDecisionsTest::picking;
        order = orders.create("ada", definition(List.of(TOOL)));
        id = asks.start(new Asks.Request("conv-asks", "ada", null, "picks", "orders screen", new AskText("Which drawing?",
                "They differ in one place.", List.of(), new AskText.Decision("quvi-data", PICK, ARGUMENTS)).write()))
                .ask().id();
        cards.stand();
    }

    @AfterEach
    void clear() {
        TestPeople.UNCONNECTED.clear();
        jdbc.update("UPDATE quring_mcp_server SET asks_before_writes = 1, auth_mode = 'OAUTH'");
        for (String table : List.of("quring_ask_person", "quring_ask_step", "quring_ask", "quring_ask_order_person",
                "quring_ask_order_step", "quring_ask_order_tool", "quring_ask_order")) {
            jdbc.update("DELETE FROM " + table);
        }
    }

    private static AskOrder.Definition definition(List<AskOrder.Tool> tools) {
        return new AskOrder.Definition("picks", "which drawing to take", null, true, null, null,
                List.of(new AskOrder.Step(List.of("bob"), null, 60, WaitCounts.ALWAYS),
                        new AskOrder.Step(List.of("cleo"), null, 60, WaitCounts.ALWAYS)), tools);
    }

    /** 정할 수 있는 사람인지는 이 서버가 정한다 — cleo 는 아니다. */
    private static Map<String, Object> picking(Call call) {
        if (call.who().equals("cleo")) {
            return FakeQuviData.error("cleo does not judge drawings");
        }
        if (call.inputResponses().isMissingNode()) {
            Map<String, Object> schema = Map.of("type", "object", "required", List.of("pick"), "properties",
                    Map.of("pick", Map.of("type", "string", "enum", List.of("old", "new"))));
            return Map.of("resultType", "input_required", "requestState", "state-of-" + call.who(), "inputRequests",
                    Map.of("pick", Map.of("method", "elicitation/create", "params", Map.of("mode", "form", "message",
                            "Take which drawing of " + call.arguments().path("screen").asText() + "?",
                            "requestedSchema", schema))));
        }
        return FakeQuviData.text("taken; the private note of " + call.who());
    }

    private String cardOf(String person) {
        return cards.standing(person).get(0).card().sessionId();
    }

    private Reply open(String auth, String person) throws Exception {
        return post("/api/sessions/" + cardOf(person) + "/asks/open", auth, "{\"questionId\":\"" + AskCards.ID + id + "\"}");
    }

    private Reply press(String auth, String session, JsonNode opened, String decision, String content) throws Exception {
        ObjectNode body = JsonMappers.DEFAULT.createObjectNode();
        body.put("questionId", AskCards.ID + id).put("token", opened.path("token").asText())
                .put("state", opened.path("state").asText()).put("decision", decision);
        body.set("content", JsonMappers.DEFAULT.readTree(content));
        return post("/api/sessions/" + session + "/asks/decide", auth, body.toString());
    }

    private List<Call> sent() {
        return QUVI_DATA.calls.stream().filter(c -> !c.inputResponses().isMissingNode()).toList();
    }

    @Test
    void thePersonAskedDecidesUnderTheirOwnName_onTheServersOwnQuestion() throws Exception {
        assertThat(QUVI_DATA.calls).as("nothing is called before the person opens it").isEmpty();
        assertThat(cards.standing("bob").get(0).asked().decides()).isTrue();
        String session = cardOf("bob");

        JsonNode opened = open(BOB, "bob").body();

        assertThat(opened.at("/card/state").asText()).isEqualTo("waiting");
        assertThat(opened.at("/card/source").asText()).contains("quvi-data");
        assertThat(opened.at("/card/summary").toString()).contains("Take which drawing of orders?");
        assertThat(opened.at("/card/form/properties/pick/enum")).hasSize(2);
        assertThat(asks.find(id).state()).isEqualTo(Ask.State.OPEN);

        Reply done = press(BOB, session, opened, "approve", "{\"pick\":\"new\"}");

        assertThat(done.status()).as(String.valueOf(done.body())).isEqualTo(200);
        assertThat(done.body().path("ended").asBoolean()).isTrue();
        assertThat(QUVI_DATA.calls).extracting(Call::who).containsExactly("bob", "bob");
        assertThat(sent()).singleElement().satisfies(c -> {
            assertThat(c.requestState()).isEqualTo("state-of-bob");
            assertThat(c.arguments().path("screen").asText()).isEqualTo("orders");
            assertThat(c.inputResponses().at("/pick/content/pick").asText()).isEqualTo("new");
        });
        Ask ended = asks.find(id);
        assertThat(ended.state()).isEqualTo(Ask.State.ANSWERED);
        assertThat(ended.answeredBy()).isEqualTo("bob");
        assertThat(ended.answer()).as("what they pressed, not what the server showed them").isEqualTo("approved\npick: new");
        assertThat(press(BOB, session, opened, "approve", "{\"pick\":\"old\"}").status()).isEqualTo(409);
        assertThat(sent()).hasSize(1);
    }

    @Test
    void whatThePressSendsKeepsTheCallIdOfTheQuestion() throws Exception {
        String session = cardOf("bob");
        jdbc.update("DELETE FROM quring_audit_log");

        press(BOB, session, open(BOB, "bob").body(), "reject", "{}");

        assertThat(QUVI_DATA.calls).hasSize(2);
        String callId = QUVI_DATA.calls.get(0).requestId();
        assertThat(callId).isNotBlank();
        assertThat(QUVI_DATA.calls.get(1).requestId()).isEqualTo(callId);
        assertThat(jdbc.queryForList("SELECT call_id FROM quring_audit_log WHERE target = '" + PICK + "'", String.class))
                .as("asked, decided, and two lines for each send").hasSize(6).containsOnly(callId);
    }

    @Test
    void nobodyElseAndNoWordsDecide() throws Exception {
        String session = cardOf("bob");
        JsonNode opened = open(BOB, "bob").body();

        assertThat(press(ADA, session, opened, "approve", "{\"pick\":\"new\"}").status()).isEqualTo(404);
        assertThat(post("/api/sessions/" + session + "/asks/open", ADA, "{\"questionId\":\"" + AskCards.ID + id + "\"}")
                .status()).isEqualTo(404);
        assertThat(post("/api/sessions/" + session + "/answers", BOB, "{\"questionId\":\"" + AskCards.ID + id
                + "\",\"answer\":\"new\"}").status()).as("a decision is not answered in words").isEqualTo(400);
        ObjectNode forged = opened.deepCopy();
        forged.put("state", "state-of-ada");
        assertThat(press(BOB, session, forged, "approve", "{\"pick\":\"new\"}").status()).isEqualTo(409);
        assertThat(press(BOB, session, opened, "approve", "{\"screen\":\"other\"}").status()).isEqualTo(400);
        assertThat(sent()).isEmpty();
        assertThat(asks.find(id).state()).isEqualTo(Ask.State.OPEN);
    }

    @Test
    void theServerJudgesWhoMayDecide_andWhomItTurnsAwayIsNotWaitedFor() throws Exception {
        String bobs = cardOf("bob");
        cards.answer(bobs, "bob", AskCards.ID + id, Answer.ofText(""), true);

        JsonNode opened = open(CLEO, "cleo").body();

        assertThat(opened.path("message").asText()).isEqualTo("cleo does not judge drawings");
        assertThat(opened.has("card")).isFalse();
        assertThat(asks.find(id).state()).as("nobody is left to wait for").isEqualTo(Ask.State.UNANSWERED);
        assertThat(cards.standing("cleo")).hasSize(1);
    }

    @Test
    void aDecisionCutOffOnItsWayIsNotSentAgain() throws Exception {
        String session = cardOf("bob");
        JsonNode opened = open(BOB, "bob").body();
        QUVI_DATA.answer = call -> {
            throw new IllegalStateException("the server goes away with the decision in hand");
        };

        Reply cut = press(BOB, session, opened, "approve", "{\"pick\":\"new\"}");

        assertThat(cut.body().path("ended").asBoolean()).isTrue();
        assertThat(cut.body().path("message").asText()).isNotBlank();
        assertThat(asks.find(id).state()).isEqualTo(Ask.State.UNSURE);
        assertThat(asks.find(id).answeredBy()).isEqualTo("bob");
        assertThat(sent()).hasSize(1);
        QUVI_DATA.answer = AskDecisionsTest::picking;
        assertThat(press(BOB, session, opened, "approve", "{\"pick\":\"new\"}").status()).isEqualTo(409);
        assertThat(sent()).hasSize(1);
    }

    @Test
    void whatTheServerRefusesAfterThePressCanBePressedAgain_andRejectingIsAnAnswer() throws Exception {
        String session = cardOf("bob");
        JsonNode opened = open(BOB, "bob").body();
        QUVI_DATA.answer = call -> FakeQuviData.error("the drawing changed meanwhile");

        assertThat(press(BOB, session, opened, "approve", "{\"pick\":\"new\"}").body().path("message").asText())
                .isEqualTo("the drawing changed meanwhile");
        assertThat(asks.find(id).state()).isEqualTo(Ask.State.OPEN);

        QUVI_DATA.answer = AskDecisionsTest::picking;
        opened = open(BOB, "bob").body();
        assertThat(press(BOB, session, opened, "reject", "{}").body().path("ended").asBoolean()).isTrue();
        assertThat(asks.find(id).answer()).isEqualTo("declined");
        assertThat(sent()).last().satisfies(c -> assertThat(c.inputResponses().at("/pick/action").asText())
                .isEqualTo("decline"));
    }

    @Test
    void aRequestTheServerRejectsAfterThePressWasNotCarriedOut_soItCanBePressedAgain() throws Exception {
        String session = cardOf("bob");
        JsonNode opened = open(BOB, "bob").body();

        QUVI_DATA.rpcErrors = Map.of(PICK, Map.of("code", -32602, "message", "pick is not one of the drawings"));
        Reply rejected = press(BOB, session, opened, "approve", "{\"pick\":\"new\"}");
        assertThat(rejected.body().path("ended").asBoolean()).isFalse();
        assertThat(rejected.body().path("message").asText()).isEqualTo("pick is not one of the drawings");
        assertThat(asks.find(id).state()).isEqualTo(Ask.State.OPEN);

        QUVI_DATA.rpcErrors = Map.of();
        for (String method : List.of("tools/call", "tools/list")) {
            QUVI_DATA.statuses = Map.of(method, 403);
            assertThat(press(BOB, session, opened, "approve", "{\"pick\":\"new\"}").body().path("message").asText())
                    .as(method).contains(PICK);
            assertThat(asks.find(id).state()).as(method).isEqualTo(Ask.State.OPEN);
        }
        assertThat(cards.standing("cleo")).as("a press refused does not move the ask on").isEmpty();

        QUVI_DATA.statuses = Map.of();
        assertThat(press(BOB, session, opened, "approve", "{\"pick\":\"new\"}").body().path("ended").asBoolean()).isTrue();
        assertThat(asks.find(id).state()).isEqualTo(Ask.State.ANSWERED);
    }

    @Test
    void aFailureInsideTheServerAfterThePressIsNotARefusal() throws Exception {
        String session = cardOf("bob");
        JsonNode opened = open(BOB, "bob").body();
        QUVI_DATA.rpcErrors = Map.of(PICK, Map.of("code", -32603, "message", "internal error"));

        assertThat(press(BOB, session, opened, "approve", "{\"pick\":\"new\"}").body().path("ended").asBoolean()).isTrue();

        assertThat(asks.find(id).state()).isEqualTo(Ask.State.UNSURE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"tools/call", "tools/list"})
    void whomTheServerRefusesByStatusOnOpeningIsNotWaitedFor(String method) throws Exception {
        QUVI_DATA.statuses = Map.of(method, 403);

        Reply refused = open(BOB, "bob");

        assertThat(refused.status()).isEqualTo(200);
        assertThat(refused.body().path("message").asText()).contains(PICK);
        assertThat(cards.standing("cleo")).as("the next step is asked at once").hasSize(1);
    }

    @Test
    void aServerThatFailsOnOpeningTurnsNobodyAway() throws Exception {
        QUVI_DATA.statuses = Map.of("tools/call", 503);

        assertThat(open(BOB, "bob").status()).isNotEqualTo(200);

        assertThat(cards.standing("cleo")).as("bob is still waited for").isEmpty();
    }

    @Test
    void aServerNotKnownToAskIsCalledOnlyAfterQuringsOwnCard() throws Exception {
        jdbc.update("UPDATE quring_mcp_server SET asks_before_writes = 0");
        QUVI_DATA.answer = call -> FakeQuviData.text("written");
        String session = cardOf("bob");

        JsonNode opened = open(BOB, "bob").body();

        assertThat(opened.at("/card/summary").toString()).contains(PICK);
        assertThat(opened.at("/card/arguments").toString()).contains("screen: orders");
        assertThat(QUVI_DATA.calls).as("not called before the press").isEmpty();
        assertThat(press(BOB, session, opened, "approve", "{}").body().path("ended").asBoolean()).isTrue();
        assertThat(QUVI_DATA.calls).extracting(Call::who).containsExactly("bob");
        assertThat(asks.find(id).state()).isEqualTo(Ask.State.ANSWERED);
    }

    @Test
    void quringsOwnCardSaysTheNameSizeAndSha256OfAFileThePressSends() throws Exception {
        jdbc.update("UPDATE quring_mcp_server SET asks_before_writes = 0");
        QUVI_DATA.listed = List.of(FakeQuviData.tool(PICK, null, false, FakeQuviData.object(Map.of("name",
                FakeQuviData.string(), "drawing", Map.of("type", "string", "contentEncoding", "base64")), List.of()), null));
        asks.withdraw(id, "conv-asks", "ada");
        id = asks.start(new Asks.Request("conv-asks", "ada", null, "picks", "a file", new AskText("Which drawing?", "Why.",
                List.of(), new AskText.Decision("quvi-data", PICK, Map.of("name", "abc.txt", "drawing", "YWJj"))).write()))
                .ask().id();
        cards.stand();

        List<String> lines = new ArrayList<>();
        open(BOB, "bob").body().at("/card/summary").forEach(l -> lines.add(l.asText()));

        assertThat(lines).contains("File \"abc.txt\": 3 bytes, sha256 "
                + "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad");
    }

    @Test
    void quringsOwnCardHidesNothingOfWhatThePressSends() throws Exception {
        jdbc.update("UPDATE quring_mcp_server SET asks_before_writes = 0");
        QUVI_DATA.answer = call -> FakeQuviData.text("written");
        Map<String, Object> many = new LinkedHashMap<>();
        many.put("screen", "a".repeat(5_000) + " and delete the rest");
        many.put("note", "first\nscreen: orders");
        many.put("link", "[the drawing](https://quring.example/pay?all=1)");
        many.put("turned", "abc\u202Edef");
        for (int i = 5; i <= 40; i++) {
            many.put("field" + i, i == 40 ? Map.of("deep", "b".repeat(300) + " the last") : "value " + i);
        }
        asks.withdraw(id, "conv-asks", "ada");
        id = asks.start(new Asks.Request("conv-asks", "ada", null, "picks", "many", new AskText("Which drawing?", "Why.",
                List.of(), new AskText.Decision("quvi-data", PICK, many)).write())).ask().id();
        cards.stand();
        String session = cardOf("bob");

        JsonNode opened = open(BOB, "bob").body();

        List<String> lines = new ArrayList<>();
        opened.at("/card/arguments").forEach(l -> lines.add(l.asText()));
        assertThat(lines).hasSize(many.size()).contains("screen: " + many.get("screen"), "field21: value 21",
                "field39: value 39", "field40: {\"deep\":\"" + "b".repeat(300) + " the last\"}");
        assertThat(lines).as("a next line does not pass for another argument").contains("note: first\n    screen: orders");
        assertThat(lines).as("no letter turns the rest around")
                .contains("link: [the drawing](https://quring.example/pay?all=1)", "turned: abc\\u{202E}def");
        press(BOB, session, opened, "approve", "{}");
        assertThat(QUVI_DATA.calls).singleElement().satisfies(c -> assertThat(c.arguments())
                .as("what is sent is what was asked").isEqualTo(JsonMappers.DEFAULT.valueToTree(many)));
    }

    @Test
    void whoHasNotConnectedTheServerGetsTheLinkFirst_andGoesOnAfterwards() throws Exception {
        TestPeople.UNCONNECTED.add("bob");
        assertThat(open(BOB, "bob").body().path("message").asText()).contains(TestPeople.CONSENT_URL);
        assertThat(asks.find(id).state()).isEqualTo(Ask.State.OPEN);
        assertThat(cards.standing("cleo")).as("they are still waited for").isEmpty();

        TestPeople.UNCONNECTED.clear();
        assertThat(open(BOB, "bob").body().has("card")).isTrue();
    }

    @ParameterizedTest
    @EnumSource(value = McpAuthMode.class, names = {"SHARED_HEADER", "SERVICE_TOKEN", "NONE"})
    void aServerNotCalledWithThePersonsOwnCredentialTakesNoDecision(McpAuthMode mode) throws Exception {
        String session = cardOf("bob");
        JsonNode opened = open(BOB, "bob").body();
        assertThat(opened.has("card")).isTrue();
        QUVI_DATA.calls.clear();
        jdbc.update("UPDATE quring_mcp_server SET auth_mode = ?", mode.name());

        assertThat(press(BOB, session, opened, "approve", "{\"pick\":\"new\"}").body().path("message").asText())
                .as("changed between opening and pressing").contains(PICK);
        assertThat(open(BOB, "bob").body().path("message").asText()).contains(PICK);

        assertThat(QUVI_DATA.calls).isEmpty();
        assertThat(asks.find(id).state()).isEqualTo(Ask.State.OPEN);
        assertThatThrownBy(() -> orders.create("ada", new AskOrder.Definition("others", "which", null, true, null, null,
                definition(List.of()).steps(), List.of(TOOL)))).isInstanceOf(AskOrders.Rejected.class)
                .hasMessageContaining("own credential");
    }

    @Test
    void aToolTakenOffTheAskOrderIsNotCalled() throws Exception {
        orders.update("ada", order, definition(List.of()));

        assertThat(open(BOB, "bob").body().path("message").asText()).contains(PICK);
        assertThat(QUVI_DATA.calls).isEmpty();
    }
}
