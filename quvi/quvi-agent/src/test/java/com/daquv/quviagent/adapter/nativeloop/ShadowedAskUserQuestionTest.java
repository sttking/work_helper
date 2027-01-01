package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.ToolDefinition;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;

/**
 * incident — 2026-12-21, #11535: a data server that offers {@code AskUserQuestion} (as quvi-data's MCP surface does for
 * other MCP clients) made every turn show the person an English internal warning. The built-in tool still wins, and
 * nothing is said to the person about it.
 */
class ShadowedAskUserQuestionTest {

    private FakeMcpServer mcp;
    private OrchestratorSession session;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of("lookup", "AskUserQuestion");
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    @Test
    void aServerOfferingTheBuiltInQuestionToolAddsNoNoticeAndTheBuiltInOneStays() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("a");
        Relay relay = new Relay(RelaySettings.DEFAULT, new TestClock(Instant.parse("2026-12-21T00:00:00Z")), e -> { });
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, relay).open(
                new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        new McpEntry(mcp.address(), () -> "token-1"), CredentialSource.none(), SandboxTier.TIER_0,
                        "owner-1"));
        EventLog log = new EventLog();
        session.events().subscribe(log);

        session.say(new UserInput("hello"));
        log.await(e -> !log.of(OrchestratorEvent.WorkflowCompleted.class).isEmpty());

        assertThat(log.of(OrchestratorEvent.Notice.class)).isEmpty();
        assertThat(llm.requests.get(0).getTools()).extracting(ToolDefinition::getName)
                .containsOnlyOnce("AskUserQuestion");
    }
}
