package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.runtime.loop.WorkflowControl;
import com.daquv.quviagent.sandbox.ExecRequest;
import com.daquv.quviagent.sandbox.ExecResult;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * Purpose: invariant — the 20 second limit belongs to the interpreter shell (tier {@code none}); a command in the container
 * runs up to the turn's tool-call limit less what the carry of {@code outputs/} needs, the model may ask for less with
 * {@code timeoutSeconds} and never for more, and only the container tier offers the argument.
 *
 * Rule: SBX-I17
 */
class BashTimeoutTest {

    private static final Duration CALL_LIMIT = Duration.ofMinutes(10);

    @TempDir
    Path root;

    private final List<Duration> seen = new ArrayList<>();

    private Executor executor(String shell) {
        return new Executor() {
            public SandboxTier tier() {
                return SHELL_PROCESS.equals(shell) ? SandboxTier.TIER_1 : SandboxTier.TIER_0;
            }

            public String shell() {
                return shell;
            }

            public boolean codeExecution() {
                return SHELL_PROCESS.equals(shell);
            }

            public ExecResult run(ExecRequest request) {
                seen.add(request.limits().timeout());
                return new ExecResult("", 0, 0, false);
            }

            public Optional<SessionProcessLauncher> launcher(String u, String c) {
                return Optional.empty();
            }

            public void discard(String u, String c) {
            }
        };
    }

    private String run(String shell, Map<String, Object> extra) throws Exception {
        SessionWorkspaceService files = SessionWorkspaceService.at(root, 1 << 20, 7);
        BashTool bash = new BashTool(files, executor(shell), new WorkspaceExtracts(new FileTextExtractor()), "u1", "c1",
                () -> 10_000, () -> false, CALL_LIMIT);
        Map<String, Object> args = new HashMap<>(extra);
        args.put("command", "ls");
        return bash.execute(new WorkflowControl("w1", e -> { }), "t1", "Bash", args);
    }

    @Test
    void aContainerCommandRunsUpToTheToolCallLimitLessTheCarryReserveAndTheModelMayAskForLess() throws Exception {
        run(Executor.SHELL_PROCESS, Map.of());
        run(Executor.SHELL_PROCESS, Map.of("timeoutSeconds", 45));
        run(Executor.SHELL_PROCESS, Map.of("timeoutSeconds", 100_000));

        assertThat(seen).containsExactly(Duration.ofSeconds(570), Duration.ofSeconds(45), Duration.ofSeconds(570));
    }

    @Test
    void theInterpreterKeepsItsTwentySecondsWhateverIsAsked() throws Exception {
        run(Executor.SHELL_INTERPRETER, Map.of());
        run(Executor.SHELL_INTERPRETER, Map.of("timeoutSeconds", 300));

        assertThat(seen).containsExactly(Duration.ofSeconds(20), Duration.ofSeconds(20));
    }

    @Test
    void aTimeoutThatIsNotAWholeNumberOfSecondsIsRefusedWithoutRunning() throws Exception {
        String zero = run(Executor.SHELL_PROCESS, Map.of("timeoutSeconds", 0));
        String text = run(Executor.SHELL_PROCESS, Map.of("timeoutSeconds", "soon"));
        String fraction = run(Executor.SHELL_PROCESS, Map.of("timeoutSeconds", 1.5));

        assertThat(List.of(zero, text, fraction)).allSatisfy(r -> assertThat(r).contains(ToolResponse.INVALID_ARGUMENT));
        assertThat(seen).isEmpty();
    }

    @Test
    void onlyTheContainerToolOffersTheArgumentAndStatesItsMaximum() {
        var container = BashTool.definition(Executor.SHELL_PROCESS, CALL_LIMIT);
        var interpreter = BashTool.definition(Executor.SHELL_INTERPRETER, CALL_LIMIT);

        assertThat(container.getDescription()).contains("timeoutSeconds", "at most 570", "timed out after N seconds");
        assertThat(container.getParameters().toString()).contains("timeoutSeconds");
        assertThat(interpreter.getParameters().toString()).doesNotContain("timeoutSeconds");
    }

    @Test
    void aToolCallLimitSmallerThanTheReserveStillLeavesOneSecond() {
        assertThat(BashTool.maxCommandSeconds(Duration.ofSeconds(10))).isEqualTo(1);
        assertThat(BashTool.maxCommandSeconds(null)).isEqualTo(570);
        assertThat(BashTool.maxCommandSeconds(Duration.ZERO)).isEqualTo(0);
    }

    @Test
    void unlimitedToolCallLimitLeavesContainerCommandsUncappedUnlessAsked() {
        var def = BashTool.definition(Executor.SHELL_PROCESS, Duration.ZERO);
        assertThat(def.getDescription()).contains("no default time limit", "timeoutSeconds");
        assertThat(def.getParameters().toString()).doesNotContain("maximum");
    }
}
