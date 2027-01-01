package com.daquv.quviagent.areas.settings;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.settings.DeploymentSettingsOperations;
import com.daquv.quviagent.settings.RoomSettings;
import com.daquv.quviagent.settings.SettingPermissions;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.contract.DeploymentSettingsApi;
import com.daquv.quviagent.store.RoomStore.Kind;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — how long messages between people are kept is changed in conversation behind the same card and record as on
 * the Settings screen, by whoever holds the permission; the card warns only when messages will be deleted by it, and a
 * person without the permission is refused at both doors.
 *
 * Rule: AGH-I35, MSG-I18
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@ExtendWith(InEnglish.class)
class RoomsAreaTest {

    private static final String PW = "pw-rooms-area-5b1c77";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private RoomSettings rooms;

    @Autowired
    private DeploymentSettingsOperations operations;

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
        TestPermissions.clear(jdbc);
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

    private Entry.Confirmation change(String person, Map<String, Object> values, Decision decision) throws Exception {
        events.clear();
        ToolHandler edit = tool(person, "EditSettings");
        CompletableFuture<String> running = InEnglish.async(() -> {
            try {
                return edit.execute(control, "call-1", "EditSettings", args("area", "rooms", "op", "set", "values", values));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard(running);
        relay.decide(card.id(), decision, person);
        assertThat(JsonMappers.DEFAULT.readTree(running.get(10, TimeUnit.SECONDS)).path("success").asBoolean())
                .isEqualTo(decision == Decision.APPROVE);
        return card;
    }

    @Test
    void whoeverHoldsThePermissionChangesItBehindACardThatWarnsOnlyWhenMessagesGo() throws Exception {
        TestPermissions.grant(jdbc, "acc", SettingPermissions.ROOM_SETTINGS_CONFIGURE);

        assertThat(change("acc", args("directDays", 30), Decision.REJECT).warning()).contains("1:1s 30 days");
        assertThat(rooms.days(Kind.DIRECT)).as("a refused card changes nothing").isZero();

        change("acc", args("directDays", 30, "agentsRead", false), Decision.APPROVE);
        assertThat(rooms.days(Kind.DIRECT)).isEqualTo(30);
        assertThat(rooms.days(Kind.GROUP)).as("each kind has its own").isZero();
        assertThat(rooms.current().agentsRead()).isFalse();
        assertThat(change("acc", args("directDays", 90), Decision.APPROVE).warning()).as("keeping longer deletes nothing")
                .isNull();
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log WHERE verb = 'SETTING_CHANGED'"
                + " AND actor = 'acc'", String.class)).containsExactlyInAnyOrder("setting:rooms.directDays 30",
                "setting:rooms.agentsRead false", "setting:rooms.directDays 90");
    }

    @Test
    void aPersonWithoutThePermissionIsRefusedAtBothDoorsAndNothingChanges() throws Exception {
        String refused = tool("acc", "EditSettings").execute(control, "c", "EditSettings",
                args("area", "rooms", "op", "set", "values", args("directDays", 1)));

        assertThat(JsonMappers.DEFAULT.readTree(refused).path("success").asBoolean()).isFalse();
        assertThat(events).isEmpty();
        assertThatThrownBy(() -> operations.changeRooms("acc", new DeploymentSettingsApi.Rooms(1, null, null, null, null)))
                .isInstanceOf(SystemAdmins.Refused.class);
        assertThat(rooms.days(Kind.DIRECT)).isZero();
    }
}
