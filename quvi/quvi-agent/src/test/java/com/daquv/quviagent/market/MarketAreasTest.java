package com.daquv.quviagent.market;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.AreaFiles;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.customcontext.CustomContextKind;
import com.daquv.quviagent.customcontext.CustomContexts;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * invariant — the market is worked in conversation through the market's own service, as the person and behind a card they
 * press: an app is put up from a bundle attached to the conversation only when the card is pressed, a pick holds what the
 * person asked, a person who does not maintain an item cannot save a revision and the refusal is recorded as the screen's
 * is, and a proposal is taken by the maintainer's card, not the proposer's. That card holds the proposal's note and every
 * value it changes, whole; what it cannot hold whole is not asked. The card that sends a Skill proposal holds the
 * description and body it changes, whole, too, and the card that sends an app proposal or saves an app revision holds every
 * file that differs from the latest revision, and what it showed is what is written, whatever the file holds by the press.
 *
 * Rule: AGH-I35 · MKT-I1 · MKT-I5 · QAP-I11 · QRG-I4
 */
@SpringBootTest
class MarketAreasTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private Market market;
    @Autowired
    private CustomContexts contexts;

    private Relay relay;
    private WorkflowControl control;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    private final AtomicInteger reads = new AtomicInteger();
    private final AreaFiles files = (name, max) -> {
        try {
            return MarketCalls.JSON.writeValueAsBytes(MarketCalls.app(name.replace(".json", ""), "Notes", "<p>" + reads.incrementAndGet() + "</p>"));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    };

    @BeforeEach
    void setUp() {
        MarketCalls.clean(jdbc);
        for (String p : List.of("bo", "cy")) {
            MarketCalls.person(jdbc, p);
        }
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        events.clear();
        control = new WorkflowControl("workflow-1", events::add);
    }

    private ToolHandler tool(String person, String name) {
        ToolGate gate = relay.gate(person, "conv-1", McpClient.none());
        return areaTools.handlers(person, gate, files).stream().filter(h -> h.canHandle(name)).findFirst().orElseThrow();
    }

    private static Map<String, Object> args(Object... kv) {
        Map<String, Object> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put((String) kv[i], kv[i + 1]);
        }
        return m;
    }

    private Entry.Confirmation awaitCard(CompletableFuture<String> running) throws Exception {
        for (int i = 0; i < 500; i++) {
            for (OrchestratorEvent e : events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    return c;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no card; the call said: " + (running.isDone() ? running.get() : "(running)"));
    }

    private JsonNode edit(String person, Map<String, Object> arguments) throws Exception {
        return edit(person, "EditMarket", arguments);
    }

    private JsonNode edit(String person, String name, Map<String, Object> arguments) throws Exception {
        events.clear();
        ToolHandler tool = tool(person, name);
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return tool.execute(control, "call-1", name, arguments);
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        // 거절은 카드 없이 곧바로 돌아온다
        String early = null;
        for (int i = 0; i < 40 && early == null; i++) {
            Thread.sleep(25);
            if (running.isDone() && events.isEmpty()) {
                early = running.get();
            }
            if (!events.isEmpty()) {
                break;
            }
        }
        if (early != null) {
            return JsonMappers.DEFAULT.readTree(early);
        }
        Entry.Confirmation card = awaitCard(running);
        relay.decide(card.id(), Decision.APPROVE, person);
        return JsonMappers.DEFAULT.readTree(running.get(10, TimeUnit.SECONDS));
    }

    @Test
    void anAppIsPutUpPickedAndProposedToThroughCardsAndOnlyTheMaintainerSavesAndDecides() throws Exception {
        assertThat(areaTools.offered("bo")).contains(SettingBundle.MARKET);

        JsonNode up = edit("bo", args("area", "market-items", "op", "add", "values", args("kind", "app", "file", "notes.json",
                "requirements", "none")));
        assertThat(up.path("success").asBoolean()).as(up.toString()).isTrue();
        String id = market.overview("bo").items().get(0).id();

        JsonNode picked = edit("cy", args("area", "market-picks", "op", "add", "id", id, "values", args("revision", 1)));
        assertThat(picked.path("success").asBoolean()).as(picked.toString()).isTrue();
        assertThat(market.item("cy", Long.parseLong(id)).mine()).isNotNull();

        // cy 는 유지 담당이 아니라 새 revision 을 저장하지 못한다 — 화면과 같은 거절이고 감사에 남는다
        JsonNode refused = edit("cy", args("area", "market-items", "op", "update", "id", id, "values",
                args("base", 1, "file", "notes.json")));
        assertThat(refused.path("success").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'MARKET_REFUSED' AND actor = 'cy'",
                Integer.class)).isPositive();

        JsonNode proposed = edit("cy", args("area", "market-proposals", "op", "add", "id", id, "values",
                args("base", 1, "file", "notes.json", "note", "tidy")));
        assertThat(proposed.path("success").asBoolean()).as(proposed.toString()).isTrue();
        String number = String.valueOf(market.proposals(Long.parseLong(id)).items().get(0).number());

        JsonNode byProposer = edit("cy", args("area", "market-proposals", "op", "approve", "id", id + "/" + number));
        assertThat(byProposer.path("success").asBoolean()).as("the proposer does not take their own proposal").isFalse();
        JsonNode taken = edit("bo", args("area", "market-proposals", "op", "approve", "id", id + "/" + number));
        assertThat(taken.path("success").asBoolean()).as(taken.toString()).isTrue();
        assertThat(market.revisions(Long.parseLong(id)).items()).hasSize(2);
    }

    @Test
    void aPickedAppIsCopiedByItsAliasInConversationAsOnTheScreen_andOnlyByWhoPickedIt() throws Exception {
        edit("bo", args("area", "market-items", "op", "add", "values", args("kind", "app", "file", "notes.json",
                "requirements", "none")));
        String id = market.overview("bo").items().get(0).id();
        Map<String, Object> copy = args("area", "apps", "op", "add", "values", args("from", "my-notes"));

        assertThat(edit("cy", "EditApps", copy).path("success").asBoolean()).as("not picked yet").isFalse();
        edit("cy", args("area", "market-picks", "op", "add", "id", id, "values", args("revision", 1, "alias", "my-notes")));
        JsonNode copied = edit("cy", "EditApps", copy);

        assertThat(copied.path("success").asBoolean()).as(copied.toString()).isTrue();
        assertThat(jdbc.queryForList("SELECT owner_user_id FROM quring_app WHERE visibility = 'PERSONAL'", String.class))
                .containsExactly("cy");
        assertThat(market.item("cy", Long.parseLong(id)).mine()).as("the pick stays").isNotNull();
    }

    @Test
    void anOwnAppIsPutUpByItsIdInConversationAsOnTheScreen() throws Exception {
        String notes = market.putUpApp("bo", MarketCalls.app("notes", "Notes", "<p>1</p>"), null).id();
        edit("cy", args("area", "market-picks", "op", "add", "id", notes, "values", args("revision", 1)));
        edit("cy", "EditApps", args("area", "apps", "op", "add", "values", args("from", "notes")));
        String own = jdbc.queryForObject("SELECT app_id FROM quring_app WHERE owner_user_id = 'cy'", String.class);

        JsonNode up = edit("cy", args("area", "market-items", "op", "add", "values", args("kind", "app", "appId", own)));

        assertThat(up.path("success").asBoolean()).as(up.toString()).isTrue();
        assertThat(market.overview("cy").items()).extracting(i -> i.name()).contains(own + "-market");
    }

    private Map<String, List<String>> cardOfTaking(String id) throws Exception {
        return cardOf("bo", args("area", "market-proposals", "op", "approve", "id", id + "/1"));
    }

    private Map<String, List<String>> cardOf(String person, Map<String, Object> arguments) throws Exception {
        JsonNode done = edit(person, arguments);
        assertThat(done.path("success").asBoolean()).as(done.toString()).isTrue();
        Entry.Confirmation card = awaitCard(CompletableFuture.completedFuture(done.toString()));
        Map<String, List<String>> rows = new HashMap<>();
        card.changes().forEach(c -> rows.put(c.target(), List.of(c.from(), c.to())));
        return rows;
    }

    private static ObjectNode notes(String html, String css) {
        ObjectNode app = MarketCalls.app("notes", "Notes", html);
        ((ObjectNode) app.get("files")).put("style.css", css);
        return app;
    }

    @Test
    void theCardThatTakesAnAppProposalHoldsItsNoteAndEveryFileItChangesWhole() throws Exception {
        String page = "<p>" + "a".repeat(5000);
        String id = market.putUpApp("bo", notes(page + "1</p>", "p{}"), null).id();
        ObjectNode proposed = notes(page + "2</p>", "p{}");
        ((ObjectNode) proposed.get("files")).put("empty.js", "");
        market.propose("cy", Long.parseLong(id), 1, "tidy", proposed, null, null);

        Map<String, List<String>> rows = cardOfTaking(id);

        assertThat(rows).containsEntry("note", List.of("(none)", "tidy"))
                .containsEntry("file index.html", List.of(page + "1</p>", page + "2</p>"))
                .containsEntry("file empty.js", List.of("(no file)", "(empty file)"))
                .doesNotContainKeys("file style.css", "file manifest.json");
    }

    @Test
    void anAppProposalTheCardCannotHoldWholeIsNotAsked() throws Exception {
        String id = market.putUpApp("bo", notes("<p>1</p>", "p{}"), null).id();
        market.propose("cy", Long.parseLong(id), 1, null, notes("b".repeat(100_001), "p{}"), null, null);

        JsonNode refused = edit("bo", args("area", "market-proposals", "op", "approve", "id", id + "/1"));

        assertThat(refused.path("error").path("code").asText()).as(refused.toString()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(events).isEmpty();
        assertThat(market.revisions(Long.parseLong(id)).items()).hasSize(1);
    }

    @Test
    void theCardThatSendsAnAppProposalOrSavesARevisionHoldsEveryChangedFileAndThatIsWhatIsWritten() throws Exception {
        String id = market.putUpApp("bo", notes("<p>old</p>", "p{}"), null).id();
        Map<String, Object> values = args("base", 1, "file", "notes.json");

        // files 는 읽을 때마다 다른 글을 준다 — 누른 뒤에 다시 읽으면 카드와 다른 것이 쓰인다
        Map<String, List<String>> proposing = cardOf("cy", args("area", "market-proposals", "op", "add", "id", id, "values",
                values));
        String proposed = market.appFiles(market.proposals(Long.parseLong(id)).items().get(0).bundleHash()).get("index.html");
        assertThat(proposing).containsEntry("file index.html", List.of("<p>old</p>", proposed))
                .containsEntry("file style.css", List.of("p{}", "(no file)"))
                .doesNotContainKey("file manifest.json");

        Map<String, List<String>> saving = cardOf("bo", args("area", "market-items", "op", "update", "id", id, "values",
                values));
        String saved = market.appFiles(market.item("bo", Long.parseLong(id)).latest().bundleHash()).get("index.html");
        assertThat(saving).containsEntry("file index.html", List.of("<p>old</p>", saved))
                .containsEntry("file style.css", List.of("p{}", "(no file)"));
        assertThat(saved).isNotEqualTo(proposed);
    }

    @Test
    void anAppBundleTheCardCannotHoldWholeIsNeitherProposedNorSaved() throws Exception {
        String id = market.putUpApp("bo", notes("b".repeat(100_001), "p{}"), null).id();
        Map<String, Object> values = args("base", 1, "file", "notes.json");

        for (JsonNode refused : List.of(
                edit("cy", args("area", "market-proposals", "op", "add", "id", id, "values", values)),
                edit("bo", args("area", "market-items", "op", "update", "id", id, "values", values)))) {
            assertThat(refused.path("error").path("code").asText()).as(refused.toString()).isEqualTo("PRECONDITION_NOT_MET");
        }
        assertThat(events).isEmpty();
        assertThat(market.proposals(Long.parseLong(id)).items()).isEmpty();
        assertThat(market.revisions(Long.parseLong(id)).items()).hasSize(1);
    }

    @Test
    void theCardThatTakesASkillProposalHoldsTheValuesItChanges() throws Exception {
        String own = contexts.createPerson("bo", "bo", CustomContextKind.SKILL, "weekly", "when asked for the report",
                "OLD-BODY").item().id();
        String id = market.putUpSkill("bo", own, null).id();
        market.propose("cy", Long.parseLong(id), 1, "shorter", null, "when asked for the report", "NEW-BODY");

        assertThat(cardOfTaking(id)).containsEntry("note", List.of("(none)", "shorter"))
                .containsEntry("body", List.of("OLD-BODY", "NEW-BODY"))
                .doesNotContainKey("description");
    }

    @Test
    void theCardThatSendsASkillProposalHoldsItsDescriptionAndBodyWhole() throws Exception {
        String old = "one line of the report. ".repeat(80);
        String own = contexts.createPerson("bo", "bo", CustomContextKind.SKILL, "weekly", "when asked for the report",
                old + "1").item().id();
        String id = market.putUpSkill("bo", own, null).id();

        Map<String, List<String>> rows = cardOf("cy", args("area", "market-proposals", "op", "add", "id", id, "values",
                args("base", 1, "note", "clearer", "description", "when asked for the weekly report", "body", old + "2")));

        assertThat(rows).containsEntry("description", List.of("when asked for the report", "when asked for the weekly report"))
                .containsEntry("body", List.of(old + "1", old + "2"))
                .containsEntry("note", List.of("(none)", "clearer"));
        assertThat(market.proposals(Long.parseLong(id)).items().get(0).body()).isEqualTo(old + "2");
    }

    @Test
    void aSkillProposalWithoutItsBodyIsRefusedWithNoCard() throws Exception {
        String own = contexts.createPerson("bo", "bo", CustomContextKind.SKILL, "weekly", "when asked for the report",
                "OLD-BODY").item().id();
        String id = market.putUpSkill("bo", own, null).id();

        JsonNode refused = edit("cy", args("area", "market-proposals", "op", "add", "id", id, "values",
                args("base", 1, "description", "when asked for the weekly report")));

        assertThat(refused.path("success").asBoolean()).as(refused.toString()).isFalse();
        assertThat(events).isEmpty();
    }

    @Test
    void nothingIsPutUpBeforeTheCardIsPressedAndAnUnknownKindIsRefusedWithNoCard() throws Exception {
        ToolHandler tool = tool("bo", "EditMarket");
        CompletableFuture<String> running = CompletableFuture.supplyAsync(() -> {
            try {
                return tool.execute(control, "call-1", "EditMarket", args("area", "market-items", "op", "add", "values",
                        args("kind", "app", "file", "notes.json")));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard(running);
        assertThat(market.overview("bo").items()).isEmpty();
        relay.decide(card.id(), Decision.REJECT, "bo");
        assertThat(JsonMappers.DEFAULT.readTree(running.get(10, TimeUnit.SECONDS)).path("error").path("code").asText())
                .isEqualTo("CONFIRMATION_REJECTED");
        assertThat(market.overview("bo").items()).isEmpty();

        events.clear();
        String refused = tool.execute(control, "call-2", "EditMarket", args("area", "market-items", "op", "add", "values",
                args("kind", "widget", "file", "notes.json")));
        assertThat(JsonMappers.DEFAULT.readTree(refused).path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(events).isEmpty();
    }
}
