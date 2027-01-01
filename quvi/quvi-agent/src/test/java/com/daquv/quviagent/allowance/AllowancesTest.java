package com.daquv.quviagent.allowance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.areas.EditAreasTool;
import com.daquv.quviagent.areas.SettingArea;
import com.daquv.quviagent.areas.SettingAreas;
import com.daquv.quviagent.areas.SettingBundle;
import com.daquv.quviagent.areas.SettingEdit;
import com.daquv.quviagent.areas.SettingRefusal;
import com.daquv.quviagent.contract.PcCallApi;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.pccall.PcGrantCopies;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.Decision;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.settings.AllowanceSettings;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.store.RoomStore;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: a person sees in one list what they allowed for good and ends it there. What is ended — withdrawn, over its period, or
 * no longer kept by the deployment, or of a conversation the person left — stops at the next act and never comes back by itself, only by the person choosing it anew. It
 * covers one exact command in one conversation, on one server, from one directory, on the PC it was made on. An
 * Access Admin ends another person's without being shown the command, on a card, while the person's own ends with none; anyone else is refused. The record names the server, never the command.
 *
 * Rule: BND-I4, BND-I9, BND-C3, BND-C4, BND-A3, RD-I6
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example"})
class AllowancesTest {

    private static final Scope RESTART = new Scope("ada", "s-1", "fleet", "box-1", "/srv/app", "systemctl restart app");

    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Allowances allowances;
    @Autowired
    private AllowanceSettings settings;
    @Autowired
    private LongTexts texts;
    @Autowired
    private List<SettingArea> areas;
    @Autowired
    private PlatformTransactionManager txm;
    @Autowired
    private SessionStore sessions;
    @Autowired
    private RoomStore rooms;
    @Autowired
    private PcGrantCopies places;
    private final List<String> cards = new CopyOnWriteArrayList<>();

    @BeforeEach
    void seed() {
        TestPermissions.clear(jdbc);
        for (String t : List.of("quring_audit_log", "quring_allowance", "quring_pc_grant", "quring_limit_version", "quring_text_store", "quring_session_member",
                "quring_mcp_server_credential")) {
            jdbc.update("DELETE FROM " + t);
        }
        jdbc.update("DELETE FROM quring_deployment_setting WHERE setting_key LIKE 'allowance.%'");
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "eve");
        TestPermissions.role(jdbc, "root", "ACCESS_ADMIN");
        TestPermissions.role(jdbc, "sam", "SYSTEM_ADMIN");
        new TransactionTemplate(txm).executeWithoutResult(s -> texts.write("pc_call", "call-1", "arguments",
                "{\"command\":\"systemctl restart app\",\"dir\":\"/srv/app\"}"));
    }

    @Test
    void itCoversTheExactCommandInItsConversationServerAndDirectoryOnly() {
        allowances.give(RESTART, "laptop", "call-1");

        assertThat(stands(RESTART)).isTrue();
        assertThat(stands(new Scope("eve", "s-1", "fleet", "box-1", "/srv/app", RESTART.command()))).isFalse();
        assertThat(stands(new Scope("ada", "s-2", "fleet", "box-1", "/srv/app", RESTART.command()))).isFalse();
        assertThat(stands(new Scope("ada", "s-1", "ship", "box-1", "/srv/app", RESTART.command()))).isFalse();
        assertThat(stands(new Scope("ada", "s-1", "fleet", "box-2", "/srv/app", RESTART.command()))).isFalse();
        assertThat(stands(new Scope("ada", "s-1", "fleet", "box-1", "/srv", RESTART.command()))).isFalse();
        assertThat(stands(new Scope("ada", "s-1", "fleet", "box-1", "/srv/app", RESTART.command() + " "))).isFalse();
    }

    @Test
    void thePersonSeesItInTheListAndEndsItThere() {
        allowances.give(RESTART, "laptop", "call-1");
        JsonNode row = json(area("allowances").read("ada")).get(0);
        assertThat(row.path("where").asText()).isEqualTo("box-1");
        assertThat(row.path("pc").asText()).isEqualTo("laptop");
        assertThat(row.path("what").asText()).isEqualTo("systemctl restart app");
        assertThat(json(area("allowances").read("eve"))).as("another person's is not in it").isEmpty();
        jdbc.update("INSERT INTO quring_session_member (session_id, member_id, kind, joined_at, left_at) VALUES ('s-gone', 'ada', 'person', ?, ?)",
                LocalDateTime.now(), LocalDateTime.now());
        allowances.give(new Scope("ada", "s-gone", "fleet", "box-1", "/srv/app", "ls"), "laptop", "call-1");
        assertThat(json(area("allowances").read("ada"))).as("nor one of a conversation the person left").hasSize(1);
        jdbc.update("DELETE FROM quring_audit_log WHERE session_id = 's-gone'");

        area("allowances").apply("ada", new SettingEdit("delete", row.path("id").asText(), Map.of()), null);

        assertThat(stands(RESTART)).isFalse();
        assertThat(json(area("allowances").read("ada"))).isEmpty();
        allowances.give(RESTART, "laptop", "call-1");
        assertThat(stands(RESTART)).as("chosen anew").isTrue();
        assertThat(lines()).containsExactly("ada|allowance:command:box-1|give", "ada|allowance:command:box-1|withdrawn",
                "ada|allowance:command:box-1|give");
    }

    @Test
    void anAccessAdminEndsAnotherPersonsWithoutTheCommandAndNobodyElseDoes() {
        allowances.give(RESTART, "laptop", "call-1");

        JsonNode seen = json(area("allowances").detail("root", "ada"));
        assertThat(seen).hasSize(1);
        assertThat(seen.toString()).doesNotContain("systemctl");
        for (String who : List.of("eve", "sam")) {
            assertThatThrownBy(() -> area("allowances").detail(who, "ada")).as(who).isInstanceOf(SettingRefusal.class);
            assertThatThrownBy(() -> area("allowances").apply(who, new SettingEdit("delete", "all", Map.of("person", "ada")), null))
                    .as(who).isInstanceOf(SettingRefusal.class);
        }
        assertThat(stands(RESTART)).isTrue();

        area("allowances").apply("root", new SettingEdit("delete", "all", Map.of("person", "ada")), null);
        assertThat(stands(RESTART)).isFalse();
        assertThat(lines()).endsWith("root|allowance:command:box-1|withdrawn");
    }

    @Test
    void theirOwnIsWithdrawnWithNoCardButNotAnothersNorThroughADoorOutsideAConversation() {
        allowances.give(RESTART, "laptop", "call-1");
        Map<String, Object> own = Map.of("area", "allowances", "op", "delete", "id", "all");

        assertThat(ToolResponse.isError(edit("ada", null, own))).as("outside a conversation the person is asked first").isTrue();
        assertThat(ToolResponse.isError(edit("root", "s-9", Map.of("area", "allowances", "op", "delete", "id", "all",
                "values", Map.of("person", "ada"))))).as("another person's is asked").isTrue();
        assertThat(stands(RESTART)).isTrue();
        assertThat(cards).containsExactly("ada", "root");

        assertThat(ToolResponse.isError(edit("ada", "s-9", own))).isFalse();
        assertThat(stands(RESTART)).isFalse();
        assertThat(cards).hasSize(2);
    }

    @Test
    void aKeyAnAdministratorWithdrawsIsRecordedWithWhoseItWas() {
        for (String who : List.of("ada", "eve")) {
            jdbc.update("INSERT INTO quring_mcp_server_credential (server_nm, user_id, secret_enc, updated_at) VALUES ('erp', ?, 'x', ?)",
                    who, LocalDateTime.now());
        }
        area("allowances").apply("root", new SettingEdit("delete", "all", Map.of("person", "ada")), null);
        area("allowances").apply("eve", new SettingEdit("delete", "all", Map.of()), null);

        assertThat(jdbc.queryForList("SELECT actor || '|' || target || '|' || reason FROM quring_audit_log"
                + " WHERE verb = 'MCP_CONNECTION_CHANGED'", String.class))
                .containsExactlyInAnyOrder("root|mcp-server:erp|disconnect:ada", "eve|mcp-server:erp|disconnect");
    }

    @Test
    void whatIsOverItsPeriodDoesNotComeBackWhenThePeriodIsLengthened() {
        allowances.give(RESTART, "laptop", "call-1");
        jdbc.update("UPDATE quring_allowance SET given_at = ?", LocalDateTime.now(ZoneOffset.UTC).minusDays(10));
        assertThat(stands(RESTART)).as("until withdrawn, until set").isTrue();

        allowances.limit("sam", new AllowanceSettings.Patch(null, 7));
        assertThat(stands(RESTART)).isFalse();
        allowances.limit("sam", new AllowanceSettings.Patch(null, 0));
        assertThat(stands(RESTART)).isFalse();
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM quring_limit_version WHERE limit_kind = 'allowances'", Integer.class))
                .isEqualTo(2);
    }

    @Test
    void whereNoneIsKeptNoneIsMadeAndThoseThatStoodAreOver() {
        allowances.give(RESTART, "laptop", "call-1");
        SettingEdit off = new SettingEdit("set", null, Map.of("kept", false));
        assertThatThrownBy(() -> area("allowance-limits").apply("ada", off, null)).isInstanceOf(SettingRefusal.class);
        assertThat(stands(RESTART)).isTrue();

        area("allowance-limits").apply("sam", off, null);
        assertThat(allowances.offered()).isFalse();
        allowances.give(RESTART, "laptop", "call-1");
        area("allowance-limits").apply("sam", new SettingEdit("set", null, Map.of("kept", true)), null);
        assertThat(stands(RESTART)).isFalse();
        assertThat(settings.get()).isEqualTo(new AllowanceSettings.Rule(true, null));
    }

    @Test
    void oneEndedOnAPcStaysEndedThereWhenTheSameIsChosenOnAnotherAndEachPcKeepsItsOwn() {
        allowances.give(RESTART, "laptop", "call-1");
        area("allowances").apply("ada", new SettingEdit("delete", "all", Map.of()), null);
        allowances.give(RESTART, "desktop", "call-1");
        assertThat(allowances.standsOn(RESTART)).as("the laptop's does not come back").containsExactly("desktop");

        allowances.give(RESTART, "laptop", "call-1");
        allowances.give(RESTART, "laptop", "call-1");
        assertThat(allowances.standsOn(RESTART)).containsExactlyInAnyOrder("laptop", "desktop");
        assertThat(json(area("allowances").read("ada")).findValuesAsText("pc")).as("the list names every PC it stands on, once")
                .containsExactlyInAnyOrder("laptop", "desktop");
    }

    @Test
    void whatWasAllowedInAConversationEndsWhenThePersonLeavesItAndDoesNotComeBackWithThem() {
        String conversation = "conv-" + UUID.randomUUID();
        sessions.open(conversation, null, "test", "ada");
        sessions.addPerson(conversation, "eve", "Eve");
        Scope inIt = new Scope("ada", conversation, "fleet", "box-1", "/srv/app", "ls");
        Scope eves = new Scope("eve", conversation, "fleet", "box-1", "/srv/app", "ls");
        allowances.give(RESTART, "laptop", "call-1");
        allowances.give(inIt, "laptop", "call-1");
        allowances.give(eves, "laptop", "call-1");
        places.heard("ada", new PcCallApi.GrantChanged("grant", "camera-once", "conversation", false, conversation, null, "laptop"),
                conversation, "laptop");
        places.heard("ada", new PcCallApi.GrantChanged("grant", "camera-always", "standing", false, conversation, null, "laptop"),
                conversation, "laptop");

        sessions.removePerson(conversation, "ada");
        assertThat(stands(inIt)).isFalse();
        assertThat(places.endedHere("ada")).as("the app is told of the one of that conversation").containsExactly("camera-once");
        // 나가기 전에 뜬 승인 창의 답이 나간 뒤에 온다.
        allowances.give(inIt, "laptop", "call-1");

        sessions.addPerson(conversation, "ada", "Ada");
        assertThat(stands(inIt)).isFalse();
        assertThat(stands(RESTART)).as("another conversation's").isTrue();
        assertThat(stands(eves)).as("another person's").isTrue();

        sessions.removePerson(conversation, "eve", "ada");
        assertThat(stands(eves)).isFalse();
        assertThat(lines().stream().filter(l -> l.endsWith("|left"))).containsExactlyInAnyOrder("ada|allowance:command:box-1|left",
                "ada|allowance:pc-place:camera-once|left", "conversation-left|allowance:command:box-1|left",
                "ada|allowance:command:box-1|left");
    }

    @Test
    void whoFallsOutOfARoomWithItsGroupLosesWhatTheyAllowedThere() {
        String room = "room-" + UUID.randomUUID();
        sessions.open(room, null, "test", "ada");
        Scope inIt = new Scope("ada", room, "fleet", "box-1", "/srv/app", "ls");
        allowances.give(inIt, "laptop", "call-1");

        rooms.sync(room, Map.of(), null);
        assertThat(stands(inIt)).isFalse();
        allowances.give(inIt, "laptop", "call-1");
        rooms.sync(room, Map.of("ada", "Ada"), null);
        assertThat(stands(inIt)).as("back in the Group").isFalse();
    }

    private boolean stands(Scope scope) {
        return allowances.standsOn(scope).contains("laptop");
    }

    /** The card, when one is put up, is declined. */
    private String edit(String person, String conversation, Map<String, Object> arguments) {
        Relay relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), AuditLog.none());
        WorkflowControl control = new WorkflowControl("workflow-1", e -> {
            if (e instanceof OrchestratorEvent.EntryStarted started && started.entry() instanceof Entry.Confirmation card) {
                cards.add(person);
                CompletableFuture.runAsync(() -> relay.decide(card.id(), Decision.REJECT, person));
            }
        });
        return new EditAreasTool(SettingBundle.SETTINGS, new SettingAreas(areas), person,
                relay.gate(person, conversation, McpClient.none())).execute(control, "call-1", "EditSettings", arguments);
    }

    private List<String> lines() {
        return jdbc.queryForList("SELECT actor || '|' || target || '|' || reason FROM quring_audit_log WHERE verb = 'ALLOWANCE_CHANGED'"
                + " ORDER BY logged_at", String.class);
    }

    private SettingArea area(String name) {
        return areas.stream().filter(a -> a.name().equals(name)).findFirst().orElseThrow();
    }

    private static JsonNode json(Object value) {
        return JsonMappers.DEFAULT.valueToTree(value);
    }
}
