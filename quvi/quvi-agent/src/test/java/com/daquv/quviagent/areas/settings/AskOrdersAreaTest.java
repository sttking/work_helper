package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.askorder.AskOrder;
import com.daquv.quviagent.askorder.AskOrderPermissions;
import com.daquv.quviagent.askorder.AskOrders;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — an Ask Order is written only by a holder of its Permission, behind a card that shows whom it asks and how
 * long it waits, and never with a value the person did not give.
 *
 * Rule: ASK-I1, ASK-I2, ASK-I3, ASK-I4
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@ExtendWith(InEnglish.class)
class AskOrdersAreaTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private AskOrders orders;

    private Relay relay;
    private WorkflowControl control;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void seed() {
        for (String t : List.of("quring_ask_order_person", "quring_ask_order_step", "quring_ask_order",
                "quring_audit_log")) {
            jdbc.update("DELETE FROM " + t);
        }
        TestPermissions.clear(jdbc);
        for (String person : List.of("ada", "bob", "cleo", "dana")) {
            TestPermissions.account(jdbc, person);
        }
        TestPermissions.grant(jdbc, "ada", AskOrderPermissions.ASK_ORDER_MANAGE);
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        events.clear();
        control = new WorkflowControl("workflow-1", events::add);
    }

    private static Map<String, Object> with(Map<String, Object> base, Object... kv) {
        Map<String, Object> m = new HashMap<>(base);
        for (int i = 0; i < kv.length; i += 2) {
            if (kv[i + 1] == null) {
                m.remove(kv[i]);
            } else {
                m.put((String) kv[i], kv[i + 1]);
            }
        }
        return m;
    }

    private static Map<String, Object> step(String person, Object wait, Object counts) {
        return with(Map.of(), "people", List.of(person), "waitMinutes", wait, "counts", counts);
    }

    private static Map<String, Object> whole() {
        return with(Map.of(), "name", "Screen picks", "description", "Which of two drawings of a screen to take",
                "askers", "everyone", "workDays", List.of("MON", "FRI"), "workFrom", "09:00", "workTo", "18:00",
                "steps", List.of(step("bob", 45, "work"), step("cleo", 600, "always")));
    }

    private ToolHandler tool(String person, String name) {
        return areaTools.handlers(person, relay.gate(person, "conv-1", McpClient.none())).stream()
                .filter(h -> h.canHandle(name)).findFirst().orElseThrow();
    }

    private JsonNode call(String person, String op, String id, Map<String, Object> values) {
        try {
            return JsonMappers.DEFAULT.readTree(tool(person, "EditSettings").execute(control, "call-1", "EditSettings",
                    with(Map.of("area", "ask-orders", "op", op, "values", values), "id", id)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 카드가 서기를 기다려 누르고, 그 카드를 돌려준다. */
    private Entry.Confirmation press(Decision decision, String op, String id, Map<String, Object> values) throws Exception {
        CompletableFuture<JsonNode> running = asking(op, id, values);
        Entry.Confirmation card = card(running);
        relay.decide(card.id(), decision, "ada");
        assertThat(running.get(10, TimeUnit.SECONDS).path("success").asBoolean()).isEqualTo(decision == Decision.APPROVE);
        return card;
    }

    private CompletableFuture<JsonNode> asking(String op, String id, Map<String, Object> values) {
        events.clear();
        return InEnglish.async(() -> call("ada", op, id, values));
    }

    private Entry.Confirmation card(CompletableFuture<JsonNode> running) throws InterruptedException {
        Entry.Confirmation card = null;
        for (int i = 0; i < 500 && card == null && !running.isDone(); i++) {
            card = events.stream().filter(OrchestratorEvent.EntryStarted.class::isInstance)
                    .map(e -> ((OrchestratorEvent.EntryStarted) e).entry()).filter(Entry.Confirmation.class::isInstance)
                    .map(Entry.Confirmation.class::cast).findFirst().orElse(null);
            Thread.sleep(10);
        }
        assertThat(card).as("no card; the call said %s", running.getNow(null)).isNotNull();
        return card;
    }

    private JsonNode stored() throws Exception {
        return JsonMappers.DEFAULT.readTree(tool("ada", "ReadSettings").execute(control, "c", "ReadSettings",
                Map.of("area", "ask-orders"))).findPath("value");
    }

    /** 지금 읽은 것에서 출발한 편집. */
    private Map<String, Object> fromNow(Object... kv) throws Exception {
        return with(with(Map.of(), "base", stored().get(0).path("revision").asLong()), kv);
    }

    private int rows() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM quring_ask_order", Integer.class);
    }

    @Test
    void whatThePersonHasNotSaidIsNamedAndNothingIsSaved() {
        String all = call("ada", "add", null, with(whole(), "askers", null, "workDays", null, "workFrom", null,
                "workTo", null, "steps", List.of(step("bob", null, "work"), step("cleo", 30, null)))).toString();

        assertThat(all).contains("askers", "step 1: waitMinutes", "step 2: counts", "working hours")
                .doesNotContain("step 1: counts", "step 2: waitMinutes");
        assertThat(call("ada", "add", null, with(whole(), "workTo", null)).toString()).contains("working hours");
        assertThat(events).as("no card is put up for what cannot be saved").isEmpty();
        assertThat(rows()).isZero();
    }

    @Test
    void theCardShowsWhomItAsksAndHowLongItWaitsAndOnlyApprovingSaves() throws Exception {
        press(Decision.REJECT, "add", null, whole());
        assertThat(rows()).isZero();

        Entry.Confirmation card = press(Decision.APPROVE, "add", null, whole());

        assertThat(card.changes().toString()).contains("bob", "45 minutes, counting working hours only", "cleo",
                "600 minutes, counting day and night", "MON, FRI 09:00-18:00 Asia/Seoul");
        assertThat(card.summary().toString()).contains("nobody approves again for each ask");
        JsonNode order = stored().get(0);
        assertThat(order.path("steps").findValuesAsText("waitMinutes")).containsExactly("45", "600");
        assertThat(order.path("steps").findValuesAsText("counts")).containsExactly("work", "always");

        String id = order.path("id").asText();
        press(Decision.APPROVE, "update", id, fromNow("steps", List.of(step("cleo", 5, "always"))));
        assertThat(stored().get(0).path("steps")).hasSize(1);
        assertThat(stored().get(0).path("name").asText()).as("what is not named stays").isEqualTo("Screen picks");

        press(Decision.APPROVE, "delete", id, fromNow());
        assertThat(rows()).isZero();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_ask_order_person", Integer.class)).isZero();
        assertThat(jdbc.queryForList("SELECT reason FROM quring_audit_log WHERE verb = 'ASK_ORDER_CHANGED' AND actor = 'ada'"
                + " AND target = ?", String.class, "ask-order:" + id))
                .containsExactlyInAnyOrder("create", "update", "delete");
    }

    @Test
    void theCardOfOneChangeStillShowsEverythingItApproves() throws Exception {
        press(Decision.APPROVE, "add", null, whole());
        String id = stored().get(0).path("id").asText();

        Entry.Confirmation card = press(Decision.APPROVE, "update", id, fromNow("description", "Only this"));

        assertThat(card.changes().toString()).contains("Only this", "bob", "45 minutes, counting working hours only",
                "cleo", "600 minutes, counting day and night", "everyone", "MON, FRI 09:00-18:00 Asia/Seoul");
        assertThat(card.summary().toString()).contains("nobody approves again for each ask");
        assertThat(call("ada", "update", id, fromNow("description", "Only this")).toString())
                .as("nothing changes, so nothing is asked").contains("NO_OP");
    }

    @Test
    void whatWasSavedWhileTheCardStoodIsNeitherOverwrittenNorDeleted() throws Exception {
        press(Decision.APPROVE, "add", null, whole());
        String id = stored().get(0).path("id").asText();
        Map<String, Object> read = fromNow();
        assertThat(call("ada", "update", id, Map.of("name", "No base")).toString()).contains("base");

        for (String op : List.of("update", "delete")) {
            Map<String, Object> mine = "update".equals(op) ? with(read, "description", "Mine") : read;
            CompletableFuture<JsonNode> running = asking(op, id, mine);
            Entry.Confirmation card = card(running);
            String theirs = "Theirs, during " + op;
            describe(theirs);
            relay.decide(card.id(), Decision.APPROVE, "ada");

            assertThat(running.get(10, TimeUnit.SECONDS).toString()).contains("Read it again");
            assertThat(stored().get(0).path("description").asText()).isEqualTo(theirs);
            assertThat(call("ada", op, id, mine).toString()).as("not even a card").contains("Read it again");
            read.put("base", stored().get(0).path("revision").asLong());
        }
    }

    /** 카드가 선 동안 다른 이가 저장한다. */
    private void describe(String description) {
        AskOrder read = orders.list("ada").get(0);
        AskOrder.Definition d = read.definition();
        orders.update("ada", read, new AskOrder.Definition(d.name(), description, d.universeId(), d.everyoneAsks(),
                d.askerGroupId(), d.workHours(), d.steps()));
    }

    @Test
    void peopleWhoCannotBeAskedAndAPersonNamedTwiceAreRefused() {
        assertThat(call("ada", "add", null, with(whole(), "steps", List.of(step("nobody", 5, "always")))).toString())
                .contains("no usable account 'nobody'");
        assertThat(call("ada", "add", null, with(whole(), "steps", List.of(step("bob", 5, "always"),
                step("bob", 5, "always")))).toString()).contains("named twice");
        assertThat(rows()).isZero();
    }

    @Test
    void withoutThePermissionNothingIsReadOrWritten() throws Exception {
        assertThat(call("dana", "add", null, whole()).path("success").asBoolean()).isFalse();
        assertThat(JsonMappers.DEFAULT.readTree(tool("dana", "ReadSettings").execute(control, "c", "ReadSettings",
                Map.of("area", "ask-orders"))).path("success").asBoolean()).isFalse();
        assertThat(events).isEmpty();
        assertThat(rows()).isZero();
    }

    @Test
    void aLimitIsOnlyWhatThePersonSaid_andCanBeTakenAwayAgain() throws Exception {
        press(Decision.APPROVE, "add", null, whole());
        JsonNode none = stored().get(0);
        assertThat(none.path("openLimit").isNull() && none.path("dayLimit").isNull()).isTrue();

        String id = none.path("id").asText();
        Entry.Confirmation card = press(Decision.APPROVE, "update", id, fromNow("openLimit", 3, "dayLimit", 2));
        assertThat(card.changes().toString()).contains("Asks at a time", "24 hours");
        assertThat(stored().get(0).path("dayLimit").asInt()).isEqualTo(2);
        assertThat(call("ada", "update", id, fromNow("dayLimit", 0)).toString()).contains("1 or more");

        Map<String, Object> clear = fromNow();
        clear.put("dayLimit", null);
        press(Decision.APPROVE, "update", id, clear);
        assertThat(stored().get(0).path("dayLimit").isNull()).isTrue();
        assertThat(stored().get(0).path("openLimit").asInt()).isEqualTo(3);
    }
}
