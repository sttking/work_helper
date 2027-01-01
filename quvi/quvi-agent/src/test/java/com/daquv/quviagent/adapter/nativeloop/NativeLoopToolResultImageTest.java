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
import com.daquv.quviagent.adapter.event.OrchestratorEvent;
import com.daquv.quviagent.llm.dto.LlmMessage;
import com.daquv.quviagent.llm.dto.LlmRequest;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * Purpose: invariant — an image an MCP server puts in a tool result reaches the model after that iteration's tool results, for that
 * turn only, and only where the model takes images and images are open to the person; otherwise the result says it was not shown.
 *
 * Rule: SBX-I9
 */
class NativeLoopToolResultImageTest {

    private static final String USER = "user-1";
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 1, 2, 3};

    @TempDir
    Path root;

    private FakeMcpServer mcp;
    private OrchestratorSession session;
    private EventLog log;

    @BeforeEach
    void setUp() throws Exception {
        mcp = new FakeMcpServer();
        mcp.advertised = List.of(FakeMcpServer.SHOT);
        mcp.shots = List.of(PNG);
    }

    @AfterEach
    void tearDown() {
        if (session != null) {
            session.close();
        }
        mcp.close();
    }

    private static ScriptedLlm llm(boolean takesImages) {
        return new ScriptedLlm(ScriptedLlm.config(false, null, 1000)) {
            @Override
            public boolean supportsImageInput() {
                return takesImages;
            }
        };
    }

    private void open(ScriptedLlm llm, boolean admitted) throws Exception {
        SessionWorkspaceService files = SessionWorkspaceService.at(root, 10 * 1024 * 1024, 7);
        session = new NativeLoopAdapter(llm, NativeLoopSettings.DEFAULT)
                .withImageAttachments((person, universe) -> admitted && USER.equals(person))
                .open(new OpenRequest("conv-shot", Optional.empty(), TurnSetup.NONE,
                        new Workspace(files, new WorkspaceExtracts(new FileTextExtractor()), USER),
                        new McpEntry(mcp.address(), () -> "tok"), CredentialSource.none(), SandboxTier.TIER_0, USER));
        log = new EventLog();
        session.events().subscribe(log);
    }

    private void run(String text) throws Exception {
        int before = log.of(OrchestratorEvent.WorkflowCompleted.class).size();
        session.say(new UserInput(text, USER));
        log.await(e -> e instanceof OrchestratorEvent.WorkflowCompleted
                && log.of(OrchestratorEvent.WorkflowCompleted.class).size() > before);
    }

    private static List<ImagePart> images(LlmRequest request) {
        return request.getMessages().stream().filter(m -> m.getParts() != null).flatMap(m -> m.getParts().stream())
                .filter(ImagePart.class::isInstance).map(ImagePart.class::cast).toList();
    }

    private static ScriptedLlm looking(ScriptedLlm llm) {
        return llm.thenLoad(FakeMcpServer.SHOT).thenTool("c1", FakeMcpServer.SHOT, Map.of()).thenText("a login page");
    }

    @Test
    void theImageFollowsTheToolResultAndIsAPlaceholderInTheNextTurn() throws Exception {
        ScriptedLlm llm = looking(llm(true)).thenText("again");
        open(llm, true);

        run("what is on the screen?");

        List<LlmMessage> seen = llm.requests.get(2).getMessages();
        assertThat(images(llm.requests.get(2))).singleElement().satisfies(i -> {
            assertThat(i.getData()).isEqualTo(PNG);
            assertThat(i.getMediaType()).isEqualTo("image/png");
        });
        assertThat(seen.get(seen.size() - 1).getRole()).isEqualTo("user");
        assertThat(seen.get(seen.size() - 2).getRole()).isEqualTo("tool");
        assertThat(seen.get(seen.size() - 2).getContent()).contains("the screen").contains("follow in the next message");

        run("and now?");

        assertThat(images(llm.requests.get(3))).isEmpty();
        assertThat(llm.requests.get(3).getMessages()).anySatisfy(m -> assertThat(m.getContent())
                .startsWith("[Image from '" + FakeMcpServer.SHOT + "'").contains("call the tool again"));
    }

    @Test
    void aModelThatTakesNoImagesReadsTheTextAndIsToldTheImageWasNotShown() throws Exception {
        ScriptedLlm llm = looking(llm(false));
        open(llm, true);

        run("look");

        assertThat(images(llm.requests.get(2))).isEmpty();
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("the screen").contains("were not shown");
    }

    @Test
    void aPersonImagesAreClosedToIsShownNone() throws Exception {
        ScriptedLlm llm = looking(llm(true));
        open(llm, false);

        run("look");

        assertThat(images(llm.requests.get(2))).isEmpty();
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("were not shown");
    }

    @Test
    void bytesThatAreNoImageAndImagesPastTheThirdAreLeftOutAndCounted() throws Exception {
        mcp.shots = List.of("not a picture".getBytes(), PNG, PNG, PNG, PNG);
        ScriptedLlm llm = looking(llm(true));
        open(llm, true);

        run("look");

        assertThat(images(llm.requests.get(2))).hasSize(3);
        assertThat(ScriptedLlm.toolResults(llm.requests.get(2)).get(1)).contains("2 image(s) of this result were not shown");
    }
}
