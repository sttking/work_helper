package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;

/**
 * invariant — the agent presents itself by the tools it has this turn: the rule for placing a card rides in the system
 * prompt only when a tool the server marks as drawing its result (an MCP Apps resource) is attached, whatever that tool is
 * named, and the person's screen language is the answer language when theirs cannot be told.
 */
class SystemPromptTest {

    private static final String CARD_RULE = "## Cards";

    private FakeMcpServer mcp;
    private OrchestratorSession session;

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        if (mcp != null) {
            mcp.close();
        }
    }

    private String firstSystemPrompt(McpEntry entry, UserInput input) throws InterruptedException {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("done");
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT,
                new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-15T00:00:00Z")), e -> { }),
                e -> HttpMcpClient.stateless(e.address(), e.token()), new TestClock(Instant.parse("2026-12-15T00:00:00Z")))
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(), entry,
                        CredentialSource.none(), SandboxTier.TIER_0, "owner-1"));
        EventLog log = new EventLog();
        session.events().subscribe(log);
        session.say(input);
        log.await(e -> !log.of(OrchestratorEvent.WorkflowCompleted.class).isEmpty());
        return llm.requests.get(0).getSystemPrompt();
    }

    @Test
    void withoutADataServerTheAgentIsNotToldItLooksUpData() throws Exception {
        String system = firstSystemPrompt(McpEntry.none(), new UserInput("너는 무엇을 할 수 있어?", "owner-1", "ko"));

        assertThat(system).doesNotContain(CARD_RULE).doesNotContain("[[data_response:")
                .contains("name only what the tools you are given in this turn do")
                .contains("The person's screen language is Korean");
    }

    @Test
    void aServersToolsWithoutACardToolBringNoCardRule() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup", FakeMcpServer.PAGE);

        String system = firstSystemPrompt(new McpEntry(mcp.address(), () -> "t"), new UserInput("hi", "owner-1", "en"));

        assertThat(system).doesNotContain(CARD_RULE).doesNotContain("[[data_response:")
                .contains("The person's screen language is English");
    }

    @Test
    void aToolThatDrawsItsResultBringsTheCardRule() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup", FakeMcpServer.CARD);

        String system = firstSystemPrompt(new McpEntry(mcp.address(), () -> "t"), new UserInput("hi", "owner-1", "en"));

        assertThat(system).contains(CARD_RULE).contains("[[data_response:");
    }
}
