package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;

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
import com.daquv.quviagent.apps.AppSaves;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.mcp.HttpMcpClient;
import com.daquv.quviagent.relay.Relay;
import com.daquv.quviagent.relay.RelaySettings;
import com.daquv.quviagent.relay.TestClock;
import com.daquv.quviagent.relay.ToolRules;
import com.daquv.quviagent.runtime.tool.canvas.SaveAsAppTool;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * boundary — a turn offers SaveAsApp by name, under the Canvas group, only when a person opened it, the deployment keeps apps and
 * the conversation has a workspace to hold the draft; a Group turns it off like any tool. The tools that list an app's Report
 * Versions and load one as a draft stand with it, since going back is a save of the loaded draft.
 *
 * Rule: QAP-I15, QAP-C6
 */
class SaveAsAppToolOfferTest {

    private static final String NAME = SaveAsAppTool.NAME;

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

    private LlmRequest turn(AppSaves saves, Workspace workspace, String owner, ToolRules rules) throws InterruptedException {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)).thenText("ok");
        TestClock clock = new TestClock(Instant.parse("2026-12-18T00:00:00Z"));
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT, new Relay(RelaySettings.DEFAULT, clock, e -> { }),
                e -> HttpMcpClient.stateless(e.address(), e.token()), clock)
                .withAppSaves(saves).withToolRules((person, universe) -> rules)
                .open(new OpenRequest("conv-1", Optional.empty(), TurnSetup.NONE, workspace,
                        new McpEntry(mcp.address(), () -> "t"), CredentialSource.none(), SandboxTier.TIER_0, owner));
        EventLog log = new EventLog();
        session.events().subscribe(log);
        session.say(new UserInput("save this draft as my app"));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted);
        return llm.requests.get(0);
    }

    private Workspace workspace() {
        return new Workspace(SessionWorkspaceService.at(root, 1024 * 1024, 7), new WorkspaceExtracts(new FileTextExtractor()),
                "ann");
    }

    @Test
    void aTurnAPersonOpenedWithAWorkspaceAndStoredAppsOffersItUnderTheCanvasGroup() throws Exception {
        LlmRequest request = turn(mock(AppSaves.class), workspace(), "ann", ToolRules.NONE);

        assertThat(ScriptedLlm.linkedTools(request)).contains(NAME, "OpenInCanvas");
        assertThat(request.getSystemPrompt()).contains("- Saved apps: " + NAME + ", ListAppReportVersions, LoadAppReportVersion"
                + " — When the user asks to save or keep the draft")
                .contains("- Canvas: OpenInCanvas, LoadFromCanvas, LookAtCanvas, ControlCanvas — ");
    }

    @Test
    void withoutAWorkspaceOrAStoreOrAPersonItIsNotOffered() throws Exception {
        assertThat(ScriptedLlm.linkedTools(turn(mock(AppSaves.class), Workspace.none(), "ann", ToolRules.NONE)))
                .doesNotContain(NAME);
        session.close();
        assertThat(ScriptedLlm.linkedTools(turn(null, workspace(), "ann", ToolRules.NONE))).doesNotContain(NAME)
                .contains("OpenInCanvas");
        session.close();
        assertThat(ScriptedLlm.linkedTools(turn(mock(AppSaves.class), workspace(), null, ToolRules.NONE)))
                .doesNotContain(NAME);
    }

    @Test
    void aGroupTurnsItOff() throws Exception {
        LlmRequest request = turn(mock(AppSaves.class), workspace(), "ann",
                new ToolRules(Set.of(NAME), Set.of()));

        assertThat(ScriptedLlm.linkedTools(request)).doesNotContain(NAME).contains("OpenInCanvas");
    }
}
