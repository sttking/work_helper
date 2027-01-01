package com.daquv.quviagent.runtime.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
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
import com.daquv.quviagent.sandbox.SandboxUnavailableException;
import com.daquv.quviagent.workspace.SessionWorkspaceService;
import com.daquv.quviagent.workspace.WorkspaceExtracts;
import com.daquv.quviagent.workspace.fileextract.FileTextExtractor;

/**
 * Purpose: incident — a sandbox docker that cannot be reached (another box, down) must reach the model as one plain
 * "sandbox is not available" result that tells it to say so to the person, with no address, path or docker message.
 *
 * Rule: SBX-I13
 */
class BashSandboxUnavailableTest {

    @TempDir
    Path root;

    private final Executor unreachable = new Executor() {
        public SandboxTier tier() {
            return SandboxTier.TIER_1;
        }

        public String shell() {
            return SHELL_PROCESS;
        }

        public boolean codeExecution() {
            return true;
        }

        public ExecResult run(ExecRequest request) throws SandboxUnavailableException {
            throw new SandboxUnavailableException("the sandbox is not available right now",
                    new java.io.IOException("tcp://10.1.2.3:2376: connection refused /etc/certs/key.pem"));
        }

        public Optional<SessionProcessLauncher> launcher(String u, String c) {
            return Optional.empty();
        }

        public void discard(String u, String c) {
        }
    };

    @Test
    void anUnreachableSandboxIsOneLineForThePersonAndNothingOfTheHost() throws Exception {
        SessionWorkspaceService files = SessionWorkspaceService.at(root, 1 << 20, 7);
        BashTool bash = new BashTool(files, unreachable, new WorkspaceExtracts(new FileTextExtractor()), "u1", "c1",
                () -> 10_000, () -> true);

        String result = bash.execute(new WorkflowControl("w1", e -> { }), "t1", "Bash", Map.of("command", "ls"));

        assertThat(result).contains("not available right now").contains("Tell the person")
                .doesNotContain("10.1.2.3").doesNotContain("key.pem").doesNotContain("connection refused");
    }
}
