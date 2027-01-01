package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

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
import com.daquv.quviagent.apps.ReportMoves;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.runtime.tool.apps.DeleteMovedReportTool;

/**
 * boundary — a turn offers the tool that deletes a moved report's original, and no tool that moves reports, only when a person
 * opened it and the data surface lists that person's reports (ListMyReports); no workspace is needed.
 *
 * Rule: QAP-C12
 */
class ReportMoveToolsOfferTest {

    private FakeMcpServer mcp;
    private OrchestratorSession session;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private LlmRequest turn(String owner, List<String> served) throws InterruptedException {
        mcp.advertised = served;
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("ok");
        TestClock clock = new TestClock(Instant.parse("2026-12-18T00:00:00Z"));
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(RelaySettings.DEFAULT, clock, e -> { }),
                e -> HttpMcpClient.stateless(e.address(), e.token()), clock)
                .withReportMoves(mock(ReportMoves.class))
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, Workspace.none(),
                        new McpEntry(mcp.address(), () -> "t"), CredentialSource.none(), SandboxTier.TIER_0, owner));
        EventLog log = new EventLog();
        session.events().subscribe(log);
        session.say(new UserInput("move my reports to apps"));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
        return llm.requests.get(0);
    }

    @Test
    void aPersonsTurnWhoseDataSurfaceListsReportsOffersThem() throws Exception {
        LlmRequest request = turn("ann", List.of("lookup", ReportMoves.LIST));

        assertThat(ScriptedLlm.linkedTools(request)).contains(DeleteMovedReportTool.NAME)
                .noneMatch(name -> name.contains("MoveReports") || name.contains("ReportMoves"));
    }

    @Test
    void withoutThePersonOrTheReportListTheyAreNotOffered() throws Exception {
        assertThat(ScriptedLlm.linkedTools(turn("ann", List.of("lookup")))).doesNotContain(DeleteMovedReportTool.NAME);
        session.close();
        assertThat(ScriptedLlm.linkedTools(turn(null, List.of("lookup", ReportMoves.LIST))))
                .doesNotContain(DeleteMovedReportTool.NAME);
    }
}
