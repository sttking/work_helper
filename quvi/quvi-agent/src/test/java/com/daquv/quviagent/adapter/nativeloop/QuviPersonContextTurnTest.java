package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.nativeloop.SessionRestoreTest.EventCollector;
import com.daquv.quviagent.customcontext.CustomContexts;
import com.daquv.quviagent.customcontext.QuviRows;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.store.SessionStore;

/**
 * boundary — a person's user-owned rows quvi-data wrote on the shared database load into quring Orchestrator's system
 * prompt as quvi-data reads them: exactly quvi-data's columns, a body quvi-data chunked over several pieces, target agents and loading
 * nodes read as the data surface's Orchestrator reads them (a legacy answer node read as the Orchestrator, a value never
 * written filled, a row from before the placement columns read from its former text fields), under {@code # User
 * memory} and {@code ## User skills}; a row that loads only in the data surface's query agent does not. Only the rows of
 * the person who opened the turn load, whatever Universe the conversation stands in, none included, and only while the
 * deployment's personal context setting is on.
 *
 * Rule: ACC-I25, ACC-I27, ACC-I3, ACC-I21, ACC-I22, ACC-A8
 */
@SpringBootTest
class QuviPersonContextTurnTest {

    private static final String ANN = "ann";
    // quvi-data 가 4000바이트 조각 둘로 나누는 본문 — 한글 한 자는 UTF-8 3바이트다.
    private static final String LONG_BODY = "가".repeat(1400) + " 끝";

    @Autowired
    private SessionStore store;
    @Autowired
    private CustomContexts contexts;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<OrchestratorSession> sessions = new ArrayList<>();

    @BeforeEach
    void setUp() {
        for (String t : List.of("quvi_agent_custom_context", "quvi_text_store")) {
            jdbc.update("DELETE FROM " + t);
        }
        jdbc.update("DELETE FROM quring_deployment_setting");
        jdbc.update("DELETE FROM quvi_user WHERE user_id IN ('ann', 'bob')");
        jdbc.update("INSERT INTO quvi_user (user_id, user_nm, universe_id) VALUES ('ann', 'ann', NULL), ('bob', 'bob', NULL)");

        QuviRows.memory(jdbc, 9_300_001L, ANN, "answers", "ORCHESTRATOR", "ORCHESTRATOR", true, LONG_BODY);
        QuviRows.memory(jdbc, 9_300_051L, ANN, "queries", "NL2SQL", "SCHEMA_LINKING,SQL_AGENT,LABEL", true,
                "QUERY-ONLY-BODY");
        QuviRows.skill(jdbc, 9_300_101L, ANN, "integers", "When numbers are shown", "NL2SQL", "SQL_AGENT,RESPONDENT",
                true, "INTEGERS-BODY");
        QuviRows.skill(jdbc, 9_300_151L, ANN, "old totals", "When totals are asked", "NL2SQL", "SQL_AGENT", true,
                "OLD-TOTALS-BODY");
        QuviRows.unmovedPlacement(jdbc, 9_300_151L, "ORCHESTRATOR", null);
        QuviRows.skill(jdbc, 9_300_201L, ANN, "old queries", "When a query is written", "NL2SQL", "SQL_AGENT", true,
                "OLD-QUERIES-BODY");
        QuviRows.unmovedPlacement(jdbc, 9_300_201L, "NL2SQL", null);
        QuviRows.skill(jdbc, 9_300_251L, ANN, "off skill", "When off", "ORCHESTRATOR", "ORCHESTRATOR", false,
                "OFF-BODY");
        QuviRows.memory(jdbc, 9_300_301L, "bob", "bobs", "ORCHESTRATOR", "ORCHESTRATOR", true, "BOB-BODY");
    }

    @AfterEach
    void tearDown() {
        sessions.forEach(OrchestratorSession::close);
    }

    private String systemPromptOfATurnIn(Long universe) throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("ok");
        String conversation = "conv-" + UUID.randomUUID().toString().substring(0, 8);
        OrchestratorSession session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(), store)
                .withCustomContext(contexts).open(new OpenRequest(conversation, Optional.empty(), TurnSetup.NONE,
                        Workspace.none(), McpEntry.none(), CredentialSource.none(), SandboxTier.TIER_0, ANN));
        sessions.add(session);
        store.stampUniverse(conversation, universe);
        EventCollector events = new EventCollector();
        session.events().subscribe(events);
        session.say(new UserInput("hi", ANN));
        events.awaitCompleted(1);
        return llm.requests.get(0).getSystemPrompt();
    }

    @Test
    void theOpenersRowsThatReachTheOrchestratorLoad() throws Exception {
        String system = systemPromptOfATurnIn(1L);

        assertThat(system).contains("# User memory\n" + LONG_BODY);
        assertThat(system).contains("## User skills\n- integers: When numbers are shown\n"
                + "- old totals: When totals are asked");
        assertThat(system).doesNotContain("QUERY-ONLY-BODY").doesNotContain("old queries")
                .doesNotContain("off skill").doesNotContain("BOB-BODY");
        assertThat(system).as("a skill's body waits for the Skill call").doesNotContain("INTEGERS-BODY");
    }

    @Test
    void theyLoadInAConversationThatStandsInNoUniverseToo() throws Exception {
        assertThat(systemPromptOfATurnIn(null)).contains("# User memory\n" + LONG_BODY).contains("- integers: ");
    }

    @Test
    void withTheDeploymentsSettingOff_noneLoad() throws Exception {
        jdbc.update("INSERT INTO quring_deployment_setting (setting_key, setting_value, updated_by, updated_at)"
                + " VALUES ('personalContext.enabled', 'false', 'root', CURRENT_TIMESTAMP)");
        String system = systemPromptOfATurnIn(1L);
        jdbc.update("DELETE FROM quring_deployment_setting");

        assertThat(system).doesNotContain("# User memory").doesNotContain("## User skills")
                .doesNotContain(LONG_BODY);
    }
}
