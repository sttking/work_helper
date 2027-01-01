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
import com.daquv.quviagent.settings.ConversationRetentionSettings;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.words.InEnglish;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * invariant — the conversation retention period the Settings screen holds is changed in conversation through the same
 * service, behind a card a System Admin presses, and the card says when conversations will be deleted; the change is
 * recorded as the screen records it.
 *
 * Rule: AGH-I35 · TR-C5
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
@ExtendWith(InEnglish.class)
class ConversationRetentionAreaTest {

    private static final String PW = "pw-retention-areas-3f8a21";

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private PasswordHasher hasher;
    @Autowired
    private AreaTools areaTools;
    @Autowired
    private ConversationRetentionSettings retention;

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

    @Test
    void thePeriodIsReadAndChangedInConversationBehindACardThatWarnsWhatItDeletes() throws Exception {
        assertThat(areaTools.offered("root")).contains(SettingBundle.SETTINGS);
        assertThat(JsonMappers.DEFAULT.readTree(tool("root", "ReadSettings").execute(control, "c", "ReadSettings",
                args("area", "conversation-retention"))).path("data").path("value").path("days").asInt()).isZero();

        ToolHandler edit = tool("root", "EditSettings");
        CompletableFuture<String> running = InEnglish.async(() -> {
            try {
                return edit.execute(control, "call-1", "EditSettings", args("area", "conversation-retention",
                        "op", "set", "values", args("days", 30)));
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        Entry.Confirmation card = awaitCard(running);

        assertThat(card.changes()).extracting(Entry.Confirmation.Change::target).containsExactly("days");
        assertThat(card.warning()).contains("30 days").contains("deleted for good");
        assertThat(retention.days()).as("nothing before the press").isZero();

        relay.decide(card.id(), Decision.APPROVE, "root");
        JsonNode result = JsonMappers.DEFAULT.readTree(running.get(10, TimeUnit.SECONDS));

        assertThat(result.path("success").asBoolean()).isTrue();
        assertThat(retention.days()).isEqualTo(30);
        assertThat(jdbc.queryForList("SELECT target || ' ' || reason FROM quring_audit_log WHERE verb = 'SETTING_CHANGED'",
                String.class)).contains("setting:conversation-retention 30");
    }

    @Test
    void aPersonWhoIsNotASystemAdminIsOfferedNothingAndAMissingDaysIsRefusedWithNoCard() throws Exception {
        // 누구에게나 열린 「내 것」 영역 때문에 Settings 쌍은 누구에게나 서지만, 보관 기간 영역은 System Admin 에게만 보인다.
        assertThat(JsonMappers.DEFAULT.readTree(tool("acc", "ReadSettings").execute(control, "c", "ReadSettings", args()))
                .path("data").path("areas").toString()).doesNotContain("conversation-retention");

        String refused = tool("root", "EditSettings").execute(control, "c", "EditSettings",
                args("area", "conversation-retention", "op", "set", "values", args()));

        assertThat(JsonMappers.DEFAULT.readTree(refused).path("error").path("code").asText()).isNotEmpty();
        assertThat(events).isEmpty();
    }
}
