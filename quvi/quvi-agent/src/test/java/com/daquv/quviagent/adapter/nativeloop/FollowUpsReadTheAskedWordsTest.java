package com.daquv.quviagent.adapter.nativeloop;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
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
import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.LlmResponse;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * Purpose: invariant — the last question the follow-up questions are made from is what the person said in the turn, never an
 * image a tool showed or the summary the conversation was folded into, though the model receives both as user messages.
 *
 * Rule: FQ-I9
 */
class FollowUpsReadTheAskedWordsTest {

    private static final String USER = "user-1";
    private static final String ASKED = "The person asked:\n";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 1, 2, 3};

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

    private static boolean isFollowUps(LlmRequest request) {
        String first = request.getMessages().get(0).getContent();
        return first != null && first.startsWith(ASKED);
    }

    /** 한 턴을 돌리고, 이어 물을 질문을 지으려고 모델이 받은 글을 돌려준다. */
    private String followUpInput(ScriptedLlm llm, String question) throws Exception {
        llm.when(FollowUpsReadTheAskedWordsTest::isFollowUps).thenText("[\"What next?\"]");
        SessionWorkspaceService files = SessionWorkspaceService.at(root, 10 * 1024 * 1024, 7);
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT.withTurnOptions(100, 300, 300, true))
                .withImageAttachments((person, universe) -> true)
                .open(new OpenRequest("conv-follow-ups", Optional.empty(), TurnSetup.NONE,
                        new Workspace(files, new WorkspaceExtracts(new FileTextExtractor()), USER),
                        new McpEntry(mcp.address(), () -> "tok"), CredentialSource.none(), SandboxTier.TIER_0, USER));
        EventLog log = new EventLog();
        session.events().subscribe(log);
        session.say(new UserInput(question, USER));
        log.await(e -> e instanceof OrchestratorEvent.EntryCompleted c && c.entry() instanceof Entry.FollowUps);
        return llm.requests.stream().filter(FollowUpsReadTheAskedWordsTest::isFollowUps).findFirst().orElseThrow()
                .getMessages().get(0).getContent();
    }

    @Test
    void anImageAToolShowedIsNotTheQuestion() throws Exception {
        mcp.advertised = List.of(FakeMcpServer.SHOT);
        mcp.shots = List.of(PNG);
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, null, 1000)) {
            @Override
            public boolean supportsImageInput() {
                return true;
            }
        };
        llm.thenLoad(FakeMcpServer.SHOT).thenTool("c1", FakeMcpServer.SHOT, Map.of()).thenText("a login page");

        assertThat(followUpInput(llm, "what is on the screen?")).startsWith(ASKED + "what is on the screen?\n");
    }

    @Test
    void aSummaryFoldedWithinTheTurnIsNotTheQuestion() throws Exception {
        ScriptedLlm llm = new ScriptedLlm(ScriptedLlm.config(false, 4_000, 1_000));
        llm.thenLoad("lookup").thenTool("b1", "lookup", Map.of("q", "r1"))
                .then(r -> ScriptedLlm.withUsage(LlmResponse.ofToolCalls(
                        List.of(ScriptedLlm.call("b2", "lookup", Map.of("q", "r2"))), null, "raw"), 5_000))
                .thenText("done");

        assertThat(followUpInput(llm, "how were sales?")).startsWith(ASKED + "how were sales?\n");
        assertThat(llm.requests).as("the conversation was folded").anyMatch(ScriptedLlm::isSummary);
    }
}
