package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.llm.dto.content.ImagePart;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.sandbox.ExecRequest;
import com.daquv.quviagent.sandbox.ExecResult;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.sandbox.SandboxFile;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * Purpose: invariant — the container tier's shell cannot call the agent's {@code view}, so a script that is only {@code view
 * <image>} is answered by the agent itself and shows the image the same way as tier {@code none}; any other script goes to
 * the container untouched. An image the shell wrote where the workspace does not follow is read from the container.
 *
 * Rule: SBX-I9
 */
class BashViewInContainerTierTest {

    private static final String USER = "u1";
    private static final String SESSION = "c1";

    @TempDir
    Path root;

    private final List<String> ran = new ArrayList<>();
    private final List<String> asked = new ArrayList<>();
    private final Map<String, SandboxFile> inContainer = new HashMap<>();

    private final Executor container = new Executor() {
        public SandboxTier tier() {
            return SandboxTier.TIER_1;
        }

        public String shell() {
            return SHELL_PROCESS;
        }

        public boolean codeExecution() {
            return true;
        }

        public ExecResult run(ExecRequest request) {
            ran.add(request.script());
            return new ExecResult("ran in the container", 0, 0, false);
        }

        @Override
        public Optional<SandboxFile> readFile(String u, String c, String path, long maxBytes) {
            asked.add(path);
            return Optional.ofNullable(inContainer.get(path));
        }

        public Optional<SessionProcessLauncher> launcher(String u, String c) {
            return Optional.empty();
        }

        public void discard(String u, String c) {
        }
    };

    @Test
    void aLoneViewIsAnsweredByTheAgentAndAnythingElseRunsInTheContainer() throws Exception {
        SessionWorkspaceService files = SessionWorkspaceService.at(root, 1 << 20, 7);
        files.put(USER, SESSION, "shot one.png", new byte[]{1, 2, 3});
        BashTool bash = new BashTool(files, container, new WorkspaceExtracts(new FileTextExtractor()), USER, SESSION,
                () -> 10_000, () -> true);
        WorkflowControl control = new WorkflowControl("w1", e -> { });

        String viewed = bash.execute(control, "t1", "Bash", Map.of("command", "view 'shot one.png'"));

        assertThat(viewed).contains("follows in the next message");
        assertThat(ran).isEmpty();
        assertThat(control.drainFollowUps()).singleElement()
                .satisfies(m -> assertThat(m.getParts()).anyMatch(ImagePart.class::isInstance));

        String listed = bash.execute(control, "t2", "Bash", Map.of("command", "ls; view 'shot one.png'"));

        assertThat(listed).contains("ran in the container");
        assertThat(ran).containsExactly("ls; view 'shot one.png'");
        assertThat(control.drainFollowUps()).isEmpty();
    }

    @Test
    void anImageOutsideOutputsIsReadFromTheContainer_andOneThatIsNowhereOrTooLargeIsSaid() throws Exception {
        SessionWorkspaceService files = SessionWorkspaceService.at(root, 1 << 20, 7);
        BashTool bash = new BashTool(files, container, new WorkspaceExtracts(new FileTextExtractor()), USER, SESSION,
                () -> 10_000, () -> true);
        WorkflowControl control = new WorkflowControl("w1", e -> { });
        inContainer.put("tmp_img/docx/page-1.png", new SandboxFile(3, new byte[]{1, 2, 3}));
        inContainer.put("/tmp/page.png", new SandboxFile(3, new byte[]{4, 5, 6}));
        inContainer.put("big.png", new SandboxFile(9L * 1024 * 1024, null));

        for (String at : List.of("tmp_img/docx/page-1.png", "/tmp/page.png")) {
            assertThat(bash.execute(control, "t1", "Bash", Map.of("command", "view " + at))).contains("follows in the next message");
            assertThat(control.drainFollowUps()).singleElement()
                    .satisfies(m -> assertThat(m.getParts()).anyMatch(ImagePart.class::isInstance));
        }
        assertThat(bash.execute(control, "t2", "Bash", Map.of("command", "view big.png"))).contains("9 MB");
        assertThat(bash.execute(control, "t3", "Bash", Map.of("command", "view none.png"))).contains("No such file");
        assertThat(control.drainFollowUps()).isEmpty();
        assertThat(ran).isEmpty();
        assertThat(asked).containsExactly("tmp_img/docx/page-1.png", "/tmp/page.png", "big.png", "none.png");
    }
}
