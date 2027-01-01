package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;

import com.daquv.quviagent.mcpregistry.OutsidePersonalServers;
import com.daquv.quviagent.mcpregistry.PersonalMcpServers;
import com.daquv.quviagent.permission.TestPermissions;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelayFace;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.support.JsonMappers;

/**
 * invariant — in a conversation Claude Code or Codex runs, the MCP Server a person registered for themselves is in the turns
 * they send in a conversation they made and in no other: not in another participant's turn there, and not in their own turn in
 * a conversation another person made. One registered, removed or registered again with another sign-in reaches the next turn of
 * a conversation already open.
 *
 * Rule: MSV-I6 · AGH-I29
 */
@SpringBootTest(properties = {"quvi.agent.issuer.url=https://quring.example",
        "test.mcp-server.url=http://127.0.0.1:1/mcp", "test.llm.model-type=vllm",
        "test.llm.model=test-model", "quvi.agent.orchestrator.relay-url=https://relay.internal:8443/mcp-relay",
        "quvi.agent.nativeloop.follow-ups=false"})
@Import(OutsidePersonalServers.class)
class PersonalServersInConversationsTest {

    @TestConfiguration
    static class Beans {
        @Bean
        @Primary
        OrchestratorAdapters standingAdapters() {
            return new OrchestratorAdapters(List.of(new ScriptedOrchestrator("claude"), new ScriptedOrchestrator("codex")),
                    "claude", a -> true);
        }
    }

    @Autowired
    private SessionService sessions;
    @Autowired
    private SessionStore store;
    @Autowired
    private PersonalMcpServers personal;
    @Autowired
    private OutsidePersonalServers.Handle outside;
    @Autowired
    private Relay relay;
    @Autowired
    private JdbcTemplate jdbc;

    private final List<String> listed = new CopyOnWriteArrayList<>();

    @BeforeEach
    void adaAndBob() {
        TestPermissions.clear(jdbc);
        TestPermissions.account(jdbc, "ada");
        TestPermissions.account(jdbc, "bob");
        outside.reset();
        outside.setting("privateAddresses", "true");
        ScriptedOrchestrator.reset();
        ScriptedOrchestrator.duringTurn = token -> listed.add(new RelayFace(relay).handle("Bearer " + token.value(),
                JsonMappers.DEFAULT.valueToTree(Map.of("jsonrpc", "2.0", "id", 1, "method", "tools/list", "params", Map.of())))
                .toString());
    }

    @AfterEach
    void leaveNothing() {
        ScriptedOrchestrator.reset();
        outside.clear();
    }

    private String conversationOf(String person, String orchestrator) {
        return sessions.create(person, person, null, null, null, null, null, orchestrator).id();
    }

    private String toolsInTheTurn(String conversation, String person) {
        listed.clear();
        sessions.say(conversation, person, "@default hello", null);
        assertThat(listed).hasSize(1);
        return listed.get(0);
    }

    @Test
    void itIsInItsPersonsTurnsInTheirOwnConversationAndInNoOther() {
        personal.register("ada", "notes", OutsidePersonalServers.ADDRESS, null);
        for (String orchestrator : List.of("claude", "codex")) {
            String adas = conversationOf("ada", orchestrator);
            store.addPerson(adas, "bob", "Bob");
            String bobs = conversationOf("bob", orchestrator);
            store.addPerson(bobs, "ada", "Ada");

            assertThat(toolsInTheTurn(adas, "ada")).as(orchestrator).contains("my_notes__read_note", "my_notes__write_note");
            assertThat(toolsInTheTurn(adas, "bob")).as(orchestrator + ", another participant").doesNotContain("my_notes");
            assertThat(toolsInTheTurn(bobs, "ada")).as(orchestrator + ", another's conversation").doesNotContain("my_notes");
        }
    }

    @Test
    void registeringAndRemovingReachTheNextTurnOfAnOpenConversation() {
        String conversation = conversationOf("ada", "claude");
        assertThat(toolsInTheTurn(conversation, "ada")).doesNotContain("my_notes");

        personal.register("ada", "notes", OutsidePersonalServers.ADDRESS, null);
        assertThat(toolsInTheTurn(conversation, "ada")).contains("my_notes__read_note");

        personal.remove("ada", "ada", "notes");
        assertThat(toolsInTheTurn(conversation, "ada")).doesNotContain("my_notes");
    }

    @Test
    void registeringAgainWithAnotherSignInReachesTheNextTurnOfAnOpenConversation() {
        personal.register("ada", "notes", OutsidePersonalServers.ADDRESS, null);
        String conversation = conversationOf("ada", "claude");
        assertThat(toolsInTheTurn(conversation, "ada")).contains("my_notes__read_note");

        personal.remove("ada", "ada", "notes");
        outside.accepts = OutsidePersonalServers.KEY;
        personal.register("ada", "notes", OutsidePersonalServers.ADDRESS, OutsidePersonalServers.KEY);
        outside.authorizations.clear();
        assertThat(toolsInTheTurn(conversation, "ada")).contains("my_notes__read_note");
        // A server that cannot be read stands with the tools it last listed, so the names alone do not tell.
        assertThat(outside.authorizations).isNotEmpty().containsOnly("Bearer " + OutsidePersonalServers.KEY);
    }
}
