package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.contract.CustomContextApi;
import com.daquv.quviagent.customcontext.CustomContextAdmin;
import com.daquv.quviagent.customcontext.CustomContextChanges;
import com.daquv.quviagent.customcontext.CustomContexts;
import com.daquv.quviagent.group.GroupRows;
import com.daquv.quviagent.mcp.McpClient;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.relay.GateWorkflow;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;

/**
 * incident — 2026-12-28: a person with no Universe could neither register a Memory or Skill nor carry one. What such a
 * person registers stands in the next turn's instructions of an orchestrator that runs its own loop (Claude Code, Codex);
 * the self-run loop's half is {@code QuviPersonContextTurnTest}.
 *
 * <p>invariant — a Group that turns the organization's memories and skills off takes them out of its members' instructions
 * and out of what they can load, and leaves every other person's instructions the same to the letter.
 *
 * Rule: ACC-I3, ACC-I25, ACC-I27, PID-I43
 */
@SpringBootTest
class PersonalContextInstructionsTest {

    private static final GateWorkflow TURN = new GateWorkflow() {
        public String workflowId() {
            return "turn-1";
        }

        public boolean isCancelled() {
            return false;
        }

        public void emit(OrchestratorEvent event) {
        }

        public String modelNote(String toolCallId) {
            return null;
        }
    };

    @Autowired
    private CustomContexts contexts;
    @Autowired
    private CustomContextAdmin admin;
    @Autowired
    private CustomContextChanges changes;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    @AfterEach
    void clean() {
        for (String t : List.of("quvi_agent_custom_context", "quvi_text_store", "quring_deployment_setting",
                "quring_custom_context", "quring_custom_context_change")) {
            jdbc.update("DELETE FROM " + t);
        }
        jdbc.update("DELETE FROM quring_text_store WHERE entity_type IN ('customContext', 'customContextChange')");
        TestPermissions.clear(jdbc);
        GroupRows.clear(jdbc);
    }

    @Test
    void whatAPersonWithNoRoleAndNoUniverseRegistersStandsInTheirNextTurnOnly() {
        TestPermissions.account(jdbc, "new");
        TestPermissions.account(jdbc, "other");
        admin.createOwn("new", new CustomContextApi.ItemInput("MEMORY", "Integers", null, "INTEGERS-ONLY"));
        admin.createOwn("new", new CustomContextApi.ItemInput("SKILL", "Weekly", "when weekly", "WEEKLY-BODY"));

        OrchestratorInstructions.Built turn = turnOf("new");
        assertThat(turn.text()).contains("INTEGERS-ONLY").contains("- Weekly: when weekly");
        assertThat(turn.held()).extracting(h -> h.body()).containsExactly("WEEKLY-BODY");
        assertThat(turnOf("other").text()).doesNotContain("INTEGERS-ONLY").doesNotContain("Weekly");
    }

    @Test
    void turningTheOrganizationsItemsOffForAGroupChangesNoOtherPersonsInstructions() {
        for (String person : List.of("root", "employee", "alone", "guest")) {
            TestPermissions.account(jdbc, person);
        }
        TestPermissions.role(jdbc, "root", "SYSTEM_ADMIN");
        TestPermissions.grantAll(jdbc, "root");
        long staff = GroupRows.group(jdbc, "Staff");
        long guests = GroupRows.group(jdbc, "Guests");
        GroupRows.member(jdbc, staff, "employee");
        GroupRows.member(jdbc, guests, "guest");
        shared(null, "MEMORY", "House rules", null, "HOUSE-RULES");
        shared(null, "SKILL", "Minutes", "when minutes", "MINUTES-BODY");
        shared(staff, "SKILL", "Quota", "when quota", "QUOTA-BODY");
        shared(guests, "SKILL", "Welcome", "when welcome", "WELCOME-BODY");
        List<String> others = List.of("employee", "alone", "root");
        List<OrchestratorInstructions.Built> before = others.stream().map(this::turnOf).toList();
        assertThat(before).allSatisfy(b -> assertThat(b.text()).contains("HOUSE-RULES", "- Minutes: when minutes"));
        assertThat(turnOf("guest").text()).as("on until it is turned off").contains("HOUSE-RULES", "- Minutes: when minutes");

        GroupRows.restrict(jdbc, guests, "FEATURE_OFF", "ORGANIZATION_CONTEXT");

        assertThat(others.stream().map(this::turnOf).toList()).as("text, skills and bodies").isEqualTo(before);
        OrchestratorInstructions.Built guest = turnOf("guest");
        assertThat(guest.text()).doesNotContain("HOUSE-RULES").doesNotContain("Minutes").contains("- Welcome: when welcome");
        assertThat(guest.held()).extracting(h -> h.body()).containsExactly("WELCOME-BODY");
    }

    private void shared(Long group, String kind, String name, String description, String body) {
        assertThat(changes.request("root", new CustomContextApi.ChangeInput("CREATE", null, kind, name, description,
                body, true, group == null ? null : String.valueOf(group))).state()).isEqualTo("APPROVED");
    }

    private OrchestratorInstructions.Built turnOf(String person) {
        Relay relay = new Relay(RelaySettings.DEFAULT, Clock.systemUTC(), AuditLog.none());
        return new OrchestratorInstructions(contexts, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC)).build(person, null, ZoneOffset.UTC, null,
                relay.gate(person, "c-1", McpClient.none()), TURN, null, "c-1", List.of());
    }
}
