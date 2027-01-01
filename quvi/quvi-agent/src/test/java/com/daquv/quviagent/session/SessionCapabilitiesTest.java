package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.adapter.nativeloop.NativeLoopAdapter;
import com.daquv.quviagent.adapter.nativeloop.NativeLoopSettings;
import com.daquv.quviagent.adapter.process.SessionProcessLauncher;
import com.daquv.quviagent.contract.ServerCapabilities;
import com.daquv.quviagent.sandbox.ExecRequest;
import com.daquv.quviagent.sandbox.ExecResult;
import com.daquv.quviagent.sandbox.Executor;
import com.daquv.quviagent.sandbox.InterpreterExecutor;
import com.daquv.quviagent.runtime.tool.webpage.WebPages;
import com.daquv.quviagent.runtime.tool.websearch.WebSearch;
import com.daquv.quviagent.runtime.tool.websearch.WebSearchBackend;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — the capabilities name the deployment's sandbox tier, and attachments, the shell and code execution of that tier
 * only when the face attaches a workspace; a tier whose executor is not behind the face never advertises a tool the model cannot see.
 * Web search is the agent's tool, not the sandbox's: it is advertised exactly when the deployment turned it on, and fetch
 * with it when the agent can fetch. Images are offered only where a workspace is attached and the model is already known to
 * take them, and dictation only where a dictation model stands, with its cap.
 *
 * Rule: SBX-C1, SBX-I7
 */
class SessionCapabilitiesTest {

    @TempDir
    Path root;

    private ServerCapabilities of(Executor executor, boolean workspace) {
        return SessionCapabilities.of(new StubAdapter(null), "m", executor, workspace);
    }

    @Test
    void tierNoneAnswersNoneAndAnInterpreterOnlyWhenAWorkspaceIsAttached() {
        Executor interpreter = new InterpreterExecutor(SessionWorkspaceService.at(root, 1 << 20, 7));

        assertThat(of(interpreter, false).sandbox().tier()).isEqualTo("none");
        assertThat(of(interpreter, false).features().shell()).isNull();
        assertThat(of(interpreter, true).features().shell()).isEqualTo("interpreter");
        assertThat(of(interpreter, true).features().codeExecution()).isFalse();
        assertThat(of(interpreter, false).features().attachments()).isFalse();
        assertThat(of(interpreter, true).features().attachments()).isTrue();
    }

    @Test
    void tierContainerAnswersContainerAndAProcessShellWithCodeExecution() {
        Executor container = new Executor() {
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
                throw new UnsupportedOperationException();
            }

            public Optional<SessionProcessLauncher> launcher(String u, String c) {
                return Optional.empty();
            }

            public void discard(String u, String c) {
            }
        };

        assertThat(of(container, false).sandbox().tier()).isEqualTo("container");
        assertThat(of(container, false).features().shell()).isNull();
        assertThat(of(container, true).features().shell()).isEqualTo("process");
        assertThat(of(container, true).features().codeExecution()).isTrue();
    }

    @Test
    void networkSearchAndFetchFollowTheDeploymentsWebSearch() {
        Executor interpreter = new InterpreterExecutor(SessionWorkspaceService.at(root, 1 << 20, 7));
        NativeLoopAdapter off = new NativeLoopAdapter(null, NativeLoopSettings.DEFAULT)
                .withWebPages(new WebPages(1000, 1000));
        NativeLoopAdapter on = off.withWebSearch(
                WebSearch.of(query -> new WebSearchBackend.Result("a", List.of(), false)));

        assertThat(SessionCapabilities.of(off, "m", interpreter, false).features().network().search()).isFalse();
        assertThat(SessionCapabilities.of(on, "m", interpreter, false).features().network().search()).isTrue();
        assertThat(SessionCapabilities.of(off, "m", interpreter, false).features().network().fetch()).isFalse();
        assertThat(SessionCapabilities.of(on, "m", interpreter, false).features().network().fetch()).isTrue();
    }

    @Test
    void imagesAreOfferedOnlyWithAWorkspaceAndAModelKnownToTakeThemAndDictationOnlyWhereItStands() {
        Executor interpreter = new InterpreterExecutor(SessionWorkspaceService.at(root, 1 << 20, 7));
        StubAdapter stub = new StubAdapter(null);
        OrchestratorAdapter takes = new OrchestratorAdapter() {
            public String id() {
                return stub.id();
            }

            public Capabilities capabilities() {
                return stub.capabilities();
            }

            public OrchestratorSession open(OpenRequest request) {
                throw new UnsupportedOperationException();
            }

            @Override
            public boolean takesImages(String person, Long universeId) {
                return "ada".equals(person);
            }
        };

        assertThat(SessionCapabilities.of(takes, "m", interpreter, true, null, "ada").features().imageInput()).isTrue();
        assertThat(SessionCapabilities.of(takes, "m", interpreter, true, null, "bob").features().imageInput())
                .as("the floor is the asking person's").isFalse();
        assertThat(SessionCapabilities.of(takes, "m", interpreter, false, null, "ada").features().imageInput()).isFalse();
        assertThat(of(interpreter, true).features().imageInput()).isFalse();
        OrchestratorAdapters both = new OrchestratorAdapters(List.of(new StubAdapter(null), takes), null, a -> true);
        ServerCapabilities each = SessionCapabilities.of(both, "m", interpreter, true, null, "ada", null, null, Long.MAX_VALUE, false, 0);
        assertThat(each.features().imageInput()).as("the default's").isFalse();
        assertThat(each.orchestrator().available()).extracting(ServerCapabilities.Available::imageInput)
                .as("each orchestrator says its own").containsExactly(false, true);
        assertThat(SessionCapabilities.of(both, "m", interpreter, false, null, "ada", null, null, Long.MAX_VALUE, false, 0).orchestrator().available())
                .extracting(ServerCapabilities.Available::imageInput).containsExactly(false, false);
        assertThat(of(interpreter, true).features().dictation()).isNull();
        assertThat(SessionCapabilities.of(takes, "m", interpreter, false, 120, "ada").features().dictation().maxSeconds())
                .isEqualTo(120L);
        assertThat(SessionCapabilities.of(takes, "m", interpreter, false, 0, "ada").features().dictation())
                .as("dictation stands and the deployment set no cap").isEqualTo(new ServerCapabilities.Dictation(null));
    }
}
