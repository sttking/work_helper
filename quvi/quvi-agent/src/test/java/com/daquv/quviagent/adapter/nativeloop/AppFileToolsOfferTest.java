package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.CredentialSource;
import com.daquv.quviagent.adapter.McpEntry;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.apps.AppTransfers;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.runtime.tool.apps.ExportAppTool;
import com.daquv.quviagent.runtime.tool.apps.ImportAppTool;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * boundary — a turn offers ExportApp and ImportApp by name, in a group of their own, only when a person opened it and the
 * conversation has a workspace for the file.
 *
 * Rule: QAP-C18
 */
class AppFileToolsOfferTest {

    @TempDir
    Path root;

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

    private LlmRequest turn(Workspace workspace, String owner) throws InterruptedException {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("ok");
        TestClock clock = new TestClock(Instant.parse("2026-12-18T00:00:00Z"));
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(RelaySettings.DEFAULT, clock, e -> { }),
                e -> HttpMcpClient.stateless(e.address(), e.token()), clock)
                .withAppTransfers(mock(AppTransfers.class))
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, workspace,
                        new McpEntry(mcp.address(), () -> "t"), CredentialSource.none(), SandboxTier.TIER_0, owner));
        EventLog log = new EventLog();
        session.events().subscribe(log);
        session.say(new UserInput("export my app"));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
        return llm.requests.get(0);
    }

    private Workspace workspace() {
        return new Workspace(SessionWorkspaceService.at(root, 1024 * 1024, 7), new WorkspaceExtracts(new FileTextExtractor()),
                "ann");
    }

    @Test
    void aTurnAPersonOpenedWithAWorkspaceOffersBothUnderTheirGroup() throws Exception {
        LlmRequest request = turn(workspace(), "ann");

        assertThat(ScriptedLlm.linkedTools(request)).contains(ExportAppTool.NAME, ImportAppTool.NAME);
        assertThat(request.getSystemPrompt()).contains("- App files: " + ExportAppTool.NAME + ", " + ImportAppTool.NAME
                + " — When the user asks to export one of their own apps");
    }

    @Test
    void withoutAWorkspaceOrAPersonNeitherIsOffered() throws Exception {
        assertThat(ScriptedLlm.linkedTools(turn(Workspace.none(), "ann")))
                .doesNotContain(ExportAppTool.NAME, ImportAppTool.NAME);
        session.close();
        assertThat(ScriptedLlm.linkedTools(turn(workspace(), null)))
                .doesNotContain(ExportAppTool.NAME, ImportAppTool.NAME);
    }
}
