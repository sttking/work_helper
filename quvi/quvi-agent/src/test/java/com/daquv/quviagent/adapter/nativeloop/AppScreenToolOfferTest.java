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
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;

/**
 * boundary — words a screen sent with an app open on it get a turn that can call that app's tools, also where there is no
 * workspace and so no Canvas; the next words typed in the same conversation do not.
 *
 * Rule: QAP-C24
 */
class AppScreenToolOfferTest {

    private FakeMcpServer mcp;
    private OrchestratorSession session;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
    }

    @AfterEach
    void tearDown() {
        session.close();
        mcp.close();
    }

    @Test
    void onlyATurnOpenedFromAnAppsScreenReachesTheApp() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("one").thenText("two");
        TestClock clock = new TestClock(Instant.parse("2026-12-18T00:00:00Z"));
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(RelaySettings.DEFAULT, clock, e -> { }),
                e -> HttpMcpClient.stateless(e.address(), e.token()), clock)
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        new McpEntry(mcp.address(), () -> "t"), CredentialSource.none(), SandboxTier.TIER_0, "ann"));

        turn(new UserInput("why did March fall", "ann", null, List.of(), null, false, List.of(), null, true, null));
        turn(new UserInput("and April", "ann"));

        assertThat(ScriptedLlm.linkedTools(llm.requests.get(0))).contains("ControlCanvas");
        assertThat(ScriptedLlm.linkedTools(llm.requests.get(1))).doesNotContain("ControlCanvas");
    }

    private void turn(UserInput input) throws InterruptedException {
        EventLog log = new EventLog();
        session.events().subscribe(log);
        session.say(input);
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
    }
}
