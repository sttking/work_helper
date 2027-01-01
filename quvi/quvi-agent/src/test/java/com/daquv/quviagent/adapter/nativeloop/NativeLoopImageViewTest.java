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
import com.daquv.quviagent.adapter.TurnSetup;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.UserInput;
import com.daquv.quviagent.adapter.Workspace;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * Purpose: invariant — 올린 그림은 Bash 의 {@code view} 로만 모델에 보이고, 그때도 모델이 그림을 받고 배포가 그림 첨부를 열었을 때만이다.
 * 그림은 도구 결과가 아니라 그 iteration 의 결과 뒤 user 메시지로 가고, 그 Workflow 에만 산다 — 다음 Workflow 의 대화에는 자리표시
 * 글만 남는다. 배포가 그림 첨부를 닫으면 모델이 그림을 받아도 작성란도 {@code view} 도 그림을 내밀지 않는다(quvi
 * {@code OrchestratorReadsImagesTest}·{@code ImageAttachmentPolicyTest} 의 주장).
 *
 * Rule: CW-I20
 */
class NativeLoopImageViewTest {

    private static final String USER = "user-1";
    private static final String SESSION = "conv-img";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 1, 2, 3};

    @TempDir
    Path root;

    private FakeMcpServer mcp;
    private SessionWorkspaceService files;
    private OrchestratorSession session;
    private EventLog log;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        files = SessionWorkspaceService.at(root, 10 * 1024 * 1024, 7);
        files.put(USER, SESSION, "shot.png", PNG);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    /** 그림을 받는지가 정해진 모델 — provider 에 묻지 않는다. */
    private static ScriptedLlm llm(boolean takesImages) {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000)) {
            @Override
            public boolean supportsImageInput() {
                return takesImages;
            }

            @Override
            public boolean supportsImageInputWithoutWaiting() {
                return takesImages;
            }
        };
    }

    private NativeLoopAdapter adapter(ScriptedLlm llm, boolean imageAttachments) {
        return new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT).withImageAttachments((person, universe) -> imageAttachments);
    }

    private void open(NativeLoopAdapter adapter) {
        session = adapter.open(new OpenRequest(SESSION, Optional.empty(), TurnSetup.NONE,
                new Workspace(files, new WorkspaceExtracts(new FileTextExtractor()), USER),
                new McpEntry(mcp.address(), () -> "tok"), CredentialSource.none(), SandboxTier.TIER_0));
        log = new EventLog();
        session.events().subscribe(log);
    }

    private void run(String text) throws Exception {
        int before = log.of(OrchestratorEvent.WorkflowCompleted.class).size();
        session.say(new UserInput(text));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted
                && log.of(OrchestratorEvent.WorkflowCompleted.class).size() > before);
    }

    private static boolean hasImage(LlmMessage m) {
        return m.getParts() != null && m.getParts().stream().anyMatch(ImagePart.class::isInstance);
    }

    private static boolean anyImage(LlmRequest request) {
        return request.getMessages().stream().anyMatch(NativeLoopImageViewTest::hasImage);
    }

    @Test
    void aViewedImageFollowsTheToolResultsAsAUserMessageAndIsGoneByTheNextWorkflow() throws Exception {
        ScriptedLlm llm = llm(true).thenLoad("Bash").thenTool("c1", "Bash", Map.of("command", "view shot.png")).thenText("a chart")
                .thenText("again");
        open(adapter(llm, true));

        run("what is in my screenshot?");

        List<LlmMessage> seen = llm.requests.get(2).getMessages();
        LlmMessage last = seen.get(seen.size() - 1);
        assertThat(hasImage(last)).isTrue();
        assertThat(last.getRole()).isEqualTo("user");
        assertThat(seen.get(seen.size() - 2).getRole()).isEqualTo("tool");
        assertThat(seen.get(seen.size() - 2).getContent()).contains("follows in the next message");

        run("and now?");

        LlmRequest next = llm.requests.get(3);
        assertThat(anyImage(next)).isFalse();
        assertThat(next.getMessages()).anySatisfy(m -> assertThat(m.getContent()).startsWith("[Image '")
                .contains("run view on it again to look"));
    }

    @Test
    void aModelThatTakesNoImagesIsToldSoAndShownNothing() throws Exception {
        ScriptedLlm llm = llm(false).thenLoad("Bash").thenTool("c1", "Bash", Map.of("command", "view shot.png")).thenText("ok");
        open(adapter(llm, true));

        run("look at it");

        assertThat(anyImage(llm.requests.get(2))).isFalse();
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("does not take images");
    }

    @Test
    void aClosedImageFloorShowsNoImageEvenToAModelThatTakesThem() throws Exception {
        ScriptedLlm llm = llm(true).thenLoad("Bash").thenTool("c1", "Bash", Map.of("command", "view shot.png")).thenText("ok");
        NativeLoopAdapter closed = adapter(llm, false);
        assertThat(closed.takesImages(USER)).isFalse();
        assertThat(adapter(llm(true), true).takesImages(USER)).isTrue();
        assertThat(adapter(llm(false), true).takesImages(USER)).isFalse();
        open(closed);

        run("look at it");

        assertThat(anyImage(llm.requests.get(2))).isFalse();
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("does not take images");
    }

    // quvi-data 의 하한선은 역할마다 다르다 — 같은 배포에서 한 사람에게는 열리고 다른 사람에게는 닫힌다.
    @Test
    void theFloorIsAskedPerPersonSoOneOpensWhereAnotherIsClosed() throws Exception {
        NativeLoopAdapter adapter = new NativeLoopAdapter(llm(true), NativeLoopSettings.DEFAULT)
                .withImageAttachments((person, universe) -> USER.equals(person));
        assertThat(adapter.takesImages(USER)).isTrue();
        assertThat(adapter.takesImages("someone-else")).isFalse();
        assertThat(adapter.takesImages(null)).isFalse();

        ScriptedLlm llm = llm(true).thenLoad("Bash").thenTool("c1", "Bash", Map.of("command", "view shot.png")).thenText("ok");
        open(new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT).withImageAttachments((person, universe) -> "someone-else".equals(person)));

        run("look at it");

        assertThat(anyImage(llm.requests.get(2))).as("the workspace's owner is closed, so nothing is shown").isFalse();
    }

    @Test
    void anotherKindOfFileAndAnImageThatCannotBeReadAreRefusedWithTheReason() throws Exception {
        files.put(USER, SESSION, "notes.txt", "hi".getBytes());
        files.put(USER, SESSION, "big.png", new byte[5 * 1024 * 1024 + 1]);
        ScriptedLlm llm = llm(true).thenLoad("Bash")
                .thenTool("c1", "Bash", Map.of("command", "view notes.txt; view big.png")).thenText("ok");
        open(adapter(llm, true));

        run("look at them");

        String result = ScriptedLlm.toolResults(llm.requests.get(2)).get(1);
        assertThat(result).contains("not an image the model takes").contains("a smaller copy could not be made");
        assertThat(anyImage(llm.requests.get(2))).isFalse();
    }
}
