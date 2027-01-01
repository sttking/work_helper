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
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.settings.AttachmentSettings;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;

/**
 * Purpose: invariant — nothing limits an attachment until a System Admin sets a limit, which they do in conversation behind a
 * card and a record; the space kept free on the disk stands from the start, and anyone else is refused.
 *
 * Rule: AGH-I35, CW-I21
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@ExtendWith(InEnglish.class)
class AttachmentLimitsAreaTest {

    private static final String PW = "pw-attachments-area-5b1c77";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private AttachmentSettings limits;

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
                return edit.execute(control, "call-1", "EditSettings", args("area", "attachment-limits", "op", "set", "values", values));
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
    void nothingIsLimitedAtFirstButTheDiskAndASystemAdminSetsALimitBehindACard() throws Exception {
        long twoGb = 2L * 1024 * 1024 * 1024;
        assertThat(limits.current()).isEqualTo(new AttachmentSettings.Current(0, 0, 0, 0, twoGb, 0, 10_000, 0, 0, List.of()));

        assertThat(change("root", args("maxFileMb", 50), Decision.REJECT).warning()).isNull();
        assertThat(limits.current().maxFileBytes()).as("a refused card changes nothing").isZero();

        change("root", args("maxFileMb", 50, "maxRoomFiles", 5, "blockedExtensions", ".EXE, bat"), Decision.APPROVE);
        assertThat(limits.current()).isEqualTo(new AttachmentSettings.Current(0, 50L * 1024 * 1024, 0, 0, twoGb, 5, 10_000, 0, 0,
                List.of("bat", "exe")));
        assertThat(change("root", args("maxFileMb", 0, "minFreeMb", 0, "maxZipFiles", 0, "maxPreviewMb", 20, "blockedExtensions", ""), Decision.APPROVE).warning())
                .contains("fill the server's disk");
        assertThat(limits.current()).isEqualTo(new AttachmentSettings.Current(0, 0, 0, 0, 0, 5, 0, 0,
                20L * 1024 * 1024, List.of()));
        assertThat(jdbc.queryForObject("SELECT setting_value FROM quring_deployment_setting"
                + " WHERE setting_key = 'attachments.blockedExtensions'", String.class))
                .as("Oracle takes no empty text in a NOT NULL column").isNotEmpty();
        assertThat(jdbc.query("SELECT target, reason FROM quring_audit_log WHERE verb = 'SETTING_CHANGED' AND actor = 'root'",
                (rs, i) -> rs.getString(1) + "=" + rs.getString(2))).as("one line for each value that changed")
                .containsExactlyInAnyOrder("setting:attachment-limits.maxFileBytes=52428800",
                        "setting:attachment-limits.maxRoomFiles=5", "setting:attachment-limits.blockedExtensions=bat:exe",
                        "setting:attachment-limits.maxFileBytes=0", "setting:attachment-limits.minFreeBytes=0",
                        "setting:attachment-limits.maxZipEntries=0", "setting:attachment-limits.maxPreviewBytes=20971520",
                        "setting:attachment-limits.blockedExtensions=none");
    }

    @Test
    void anyoneElseIsRefusedAndANegativeLimitIsToo() throws Exception {
        for (String person : List.of("acc", "root")) {
            String said = tool(person, "EditSettings").execute(control, "c", "EditSettings", args("area", "attachment-limits",
                    "op", "set", "values", args("maxFiles", "root".equals(person) ? -1 : 3)));
            assertThat(JsonMappers.DEFAULT.readTree(said).path("success").asBoolean()).as(person).isFalse();
        }
        assertThat(events).isEmpty();
        assertThat(limits.current().maxFiles()).isZero();
    }
}
