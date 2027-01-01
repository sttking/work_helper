package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.askorder.AskOrderPermissions;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — holidays are written only by who may write Ask Orders, behind a card that shows each day, and are none until then.
 *
 * Rule: ASK-I15
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
class HolidaysAreaTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AreaTools areaTools;

    private Relay relay;
    private WorkflowControl control;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void seed() {
        for (String t : List.of("quring_holiday", "quring_audit_log")) {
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

    @AfterEach
    void leaveNoHoliday() {
        jdbc.update("DELETE FROM quring_holiday");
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

    private ToolHandler tool(String person, String name) {
        return areaTools.handlers(person, relay.gate(person, "conv-1", McpClient.none())).stream()
                .filter(h -> h.canHandle(name)).findFirst().orElseThrow();
    }

    private JsonNode call(String person, String op, String id, Map<String, Object> values) {
        try {
            return JsonMappers.DEFAULT.readTree(tool(person, "EditSettings").execute(control, "call-1", "EditSettings",
                    with(Map.of("area", "holidays", "op", op, "values", values), "id", id)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** 카드가 서기를 기다려 누르고, 그 카드를 돌려준다. */
    private Entry.Confirmation press(Decision decision, String op, String id, Map<String, Object> values) throws Exception {
        events.clear();
        CompletableFuture<JsonNode> running = CompletableFuture.supplyAsync(() -> call("ada", op, id, values));
        Entry.Confirmation card = null;
        for (int i = 0; i < 500 && card == null && !running.isDone(); i++) {
            card = events.stream().filter(OrchestratorEvent.EntryStarted.class::isInstance)
                    .map(e -> ((OrchestratorEvent.EntryStarted) e).entry()).filter(Entry.Confirmation.class::isInstance)
                    .map(Entry.Confirmation.class::cast).findFirst().orElse(null);
            Thread.sleep(10);
        }
        assertThat(card).as("no card; the call said %s", running.getNow(null)).isNotNull();
        relay.decide(card.id(), decision, "ada");
        assertThat(running.get(10, TimeUnit.SECONDS).path("success").asBoolean()).isEqualTo(decision == Decision.APPROVE);
        return card;
    }

    private JsonNode reading(String person) throws Exception {
        return JsonMappers.DEFAULT.readTree(tool(person, "ReadSettings").execute(control, "c", "ReadSettings",
                Map.of("area", "holidays")));
    }

    private List<String> stored(String field) throws Exception {
        return reading("ada").findPath("value").findValuesAsText(field);
    }

    private static Map<String, Object> days(Object... days) {
        return Map.of("days", List.of(days));
    }

    @Test
    void daysAreAddedRenamedAndDeletedAfterThePress() throws Exception {
        assertThat(stored("date")).as("none ship with the product").isEmpty();
        press(Decision.REJECT, "add", null, days(Map.of("date", "2027-03-01")));
        assertThat(stored("date")).isEmpty();

        Entry.Confirmation card = press(Decision.APPROVE, "add", null,
                days(Map.of("date", "2027-03-01"), Map.of("date", "2027-01-01", "name", "새해")));
        assertThat(card.changes().toString()).contains("2027-01-01", "새해", "2027-03-01");
        press(Decision.APPROVE, "add", null, days(Map.of("date", "2027-03-01", "name", "기념일")));
        assertThat(stored("name")).containsExactly("새해", "기념일");

        press(Decision.APPROVE, "delete", null, days(Map.of("date", "2027-01-01")));
        assertThat(stored("date")).containsExactly("2027-03-01");
        assertThat(call("ada", "delete", null, days(Map.of("date", "2027-01-01"))).toString()).contains("not a holiday");
        assertThat(call("ada", "add", null, days(Map.of("date", "2027-02-30"))).toString()).contains("not a date");
    }

    @Test
    void withoutThePermissionNothingIsReadOrWritten() throws Exception {
        assertThat(call("dana", "add", null, days(Map.of("date", "2027-01-01"))).path("success").asBoolean()).isFalse();
        assertThat(reading("dana").path("success").asBoolean()).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_holiday", Integer.class)).isZero();
    }
}
