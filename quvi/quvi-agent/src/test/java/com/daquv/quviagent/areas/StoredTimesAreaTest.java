package com.daquv.quviagent.areas;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — a System Admin moves the stored times to UTC and back in a conversation, only by pressing the card, and each move
 * leaves an Audit Log line; a move with nothing to do is refused before a card.
 *
 * Rule: DL-I27
 */
@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:storedtimesarea;DB_CLOSE_DELAY=-1",
        "quvi.agent.stored-time.former-zone=Asia/Seoul"})
class StoredTimesAreaTest {

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AreaTools areaTools;

    private final List<String> audit = new CopyOnWriteArrayList<>();
    private final Relay relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> audit.add(e.toString()));

    @Test
    void movingBackWhatWasNeverMovedIsRefusedWithoutACard() throws Exception {
        admin();
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = 'storedTime.movedFrom'");
        List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

        JsonNode answer = JsonMappers.DEFAULT.readTree(edit(events, "restore").get(20, TimeUnit.SECONDS));

        assertThat(answer.path("success").asBoolean()).isFalse();
        assertThat(answer.toString()).contains("nothing to move back");
        assertThat(events).isEmpty();
    }

    @Test
    void thePressedCardMovesThemBackAndLeavesALine() throws Exception {
        admin();
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key = 'storedTime.movedFrom'");
        jdbc.update("INSERT INTO quring_deployment_setting (setting_key, setting_value, updated_by, updated_at)"
                + " VALUES ('storedTime.movedFrom', 'jvm:Asia/Seoul', 'system', CURRENT_TIMESTAMP)");
        List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

        CompletableFuture<String> running = edit(events, "restore");
        Entry.Confirmation card = card(events, running);
        assertThat(mark()).isEqualTo("utc");
        relay.decide(card.id(), Decision.APPROVE, "times-admin");
        JsonNode answer = JsonMappers.DEFAULT.readTree(running.get(60, TimeUnit.SECONDS));

        assertThat(answer.path("success").asBoolean()).as(answer.toString()).isTrue();
        assertThat(mark()).isEqualTo("jvm:Asia/Seoul");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_audit_log WHERE verb = 'SETTING_CHANGED'"
                + " AND actor = 'times-admin'", Long.class)).isEqualTo(1);

        events.clear();
        CompletableFuture<String> again = edit(events, "run");
        relay.decide(card(events, again).id(), Decision.APPROVE, "times-admin");
        assertThat(again.get(60, TimeUnit.SECONDS)).contains("\"to\":\"utc\"");
        assertThat(mark()).isEqualTo("utc");
    }

    private String mark() {
        return jdbc.queryForObject("SELECT setting_value FROM quring_deployment_setting WHERE setting_key = 'storedTime.basis'",
                String.class);
    }

    private void admin() {
        jdbc.update("DELETE FROM quvi_user_role WHERE user_id = 'times-admin'");
        jdbc.update("DELETE FROM quvi_user WHERE user_id = 'times-admin'");
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password, link_entry_allowed,"
                + " ui_probe_allowed) VALUES ('times-admin', 'x', 'times-admin', NULL, 0, 0, 0)");
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by, granted_at)"
                + " VALUES (9662, 'times-admin', 'SYSTEM_ADMIN', 'DIRECT', 'x', CURRENT_TIMESTAMP)");
    }

    private CompletableFuture<String> edit(List<OrchestratorEvent> events, String op) {
        ToolGate gate = relay.gate("times-admin", "conv-1", McpClient.none());
        ToolHandler tool = areaTools.handlers("times-admin", gate).stream().filter(h -> h.canHandle("EditSettings")).findFirst()
                .orElseThrow();
        WorkflowControl control = new WorkflowControl("workflow-1", events::add);
        return CompletableFuture.supplyAsync(() -> {
            try {
                return tool.execute(control, "call-1", "EditSettings", Map.of("area", "stored-times", "op", op));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private static Entry.Confirmation card(List<OrchestratorEvent> events, CompletableFuture<String> running) throws Exception {
        for (int i = 0; i < 1000; i++) {
            for (OrchestratorEvent e : events) {
                if (e instanceof OrchestratorEvent.EntryStarted s && s.entry() instanceof Entry.Confirmation c) {
                    return c;
                }
            }
            Thread.sleep(10);
        }
        throw new AssertionError("no card; the call said: " + (running.isDone() ? running.get() : "(running)"));
    }
}
