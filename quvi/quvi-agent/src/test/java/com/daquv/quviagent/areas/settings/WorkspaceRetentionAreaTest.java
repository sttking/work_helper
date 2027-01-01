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

import com.daquv.quviagent.account.PasswordHasher;
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.AreaTools;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.ToolGate;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolHandler;
import com.daquv.quviagent.settings.WorkspaceRetentionSettings;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — how long a conversation's files are kept is read and changed in conversation by a System Admin, behind a
 * card that warns of the files already past a shorter period, and does not warn when nothing more is deleted.
 *
 * Rule: AGH-I35 · CFL-I6
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@ExtendWith(InEnglish.class)
class WorkspaceRetentionAreaTest {

    private static final String PW = "pw-file-retention-areas-5c1d90";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private WorkspaceRetentionSettings retention;

    private Relay relay;
    private WorkflowControl control;
    private final List<OrchestratorEvent> events = new CopyOnWriteArrayList<>();

    @BeforeEach
    void seed() {
        for (String t : List.of("quvi_user", "quvi_user_role", "quvi_custom_role", "quvi_custom_role_member",
                "quvi_user_second_factor", "quvi_user_recovery_code", "quvi_login_session", "quring_audit_log",
                "quring_deployment_setting")) {
            jdbc.update("DELETE FROM " + t);
        }
        user("root", "SYSTEM_ADMIN", 1);
        user("acc", "ACCESS_ADMIN", 2);
        relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), e -> { });
        events.clear();
        control = new WorkflowControl("workflow-1", events::add);
    }

    private void user(String id, String role, long roleId) {
        jdbc.update("INSERT INTO quvi_user (user_id, user_pwd, user_nm, universe_id, must_change_password,"
                + " link_entry_allowed, ui_probe_allowed) VALUES (?, ?, ?, NULL, 0, 0, 0)", id, hasher.hash(PW), id);
        jdbc.update("INSERT INTO quvi_user_role (user_role_id, user_id, role_cd, source_cd, granted_by,"
                + " granted_at) VALUES (?, ?, ?, 'DIRECT', 'root', CURRENT_TIMESTAMP)", roleId, id, role);
    }

    private ToolHandler tool(String person, String name) {
        ToolGate gate = relay.gate(person, "conv-1", McpClient.none());
        return areaTools.handlers(person, gate).stream().filter(h -> h.canHandle(name)).findFirst().orElseThrow();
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
        throw new AssertionError("no confirmation card was put up; the call said: " + (running.isDone() ? running.get() : "(running)"));
    }

    private CompletableFuture<String> set(Integer days) {
        events.clear();
        ToolHandler edit = tool("root", "EditSettings");
        return InEnglish.async(() -> {
            try {
                return edit.execute(control, "call-1", "EditSettings", args("area", "workspace-retention",
                        "op", "set", "values", args("days", days)));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
    }

    private void approve(Entry.Confirmation card, CompletableFuture<String> running) throws Exception {
        relay.decide(card.id(), Decision.APPROVE, "root");
        assertThat(JsonMappers.DEFAULT.readTree(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean()).isTrue();
    }

    @Test
    void theCardWarnsOfTheFilesAShorterPeriodDeletesAndTheSavedValueStandsAtOnce() throws Exception {
        assertThat(areaTools.offered("root")).contains(SettingBundle.SETTINGS);
        JsonNode value = JsonMappers.DEFAULT.readTree(tool("root", "ReadSettings").execute(control, "c", "ReadSettings",
                args("area", "workspace-retention"))).path("data").path("value");
        assertThat(value.path("days").asInt()).isEqualTo(90);
        assertThat(value.path("stored").asBoolean()).isFalse();

        CompletableFuture<String> shorter = set(30);
        Entry.Confirmation card = awaitCard(shorter);
        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).containsExactly("days");
        assertThat(card.warning()).contains("30 days").contains("deleted for good").contains("next cleanup");
        assertThat(retention.days()).as("nothing before the press").isEqualTo(90);
        approve(card, shorter);
        assertThat(retention.days()).isEqualTo(30);

        CompletableFuture<String> forever = set(0);
        Entry.Confirmation keeps = awaitCard(forever);
        assertThat(keeps.warning()).as("keeping forever deletes nothing").isNull();
        approve(keeps, forever);
        assertThat(retention.days()).isZero();

        CompletableFuture<String> cleared = set(null);
        Entry.Confirmation back = awaitCard(cleared);
        assertThat(back.warning()).as("the deployment's value deletes again").contains("90 days");
        approve(back, cleared);
        assertThat(retention.current().stored()).isFalse();

        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log WHERE verb = 'SETTING_CHANGED'",
                String.class)).containsExactlyInAnyOrder("setting:workspace-retention 30",
                "setting:workspace-retention 0", "setting:workspace-retention default");
    }

    @Test
    void aPersonWhoIsNotASystemAdminIsOfferedNothingAndAMissingDaysIsRefusedWithNoCard() throws Exception {
        assertThat(JsonMappers.DEFAULT.readTree(tool("acc", "ReadSettings").execute(control, "c", "ReadSettings", args()))
                .path("data").path("areas").toString()).doesNotContain("workspace-retention");

        String refused = tool("root", "EditSettings").execute(control, "c", "EditSettings",
                args("area", "workspace-retention", "op", "set", "values", args()));

        assertThat(JsonMappers.DEFAULT.readTree(refused).path("error").path("code").asText()).isNotEmpty();
        assertThat(events).isEmpty();
    }
}
