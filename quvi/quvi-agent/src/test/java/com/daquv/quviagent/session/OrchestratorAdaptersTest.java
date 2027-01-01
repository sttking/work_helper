package com.daquv.quviagent.session;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.Capabilities;
import com.daquv.quviagent.adapter.OpenRequest;
import com.daquv.quviagent.adapter.OrchestratorAdapter;
import com.daquv.quviagent.adapter.OrchestratorSession;
import com.daquv.quviagent.contract.ServerCapabilities;
import com.daquv.quviagent.sandbox.InterpreterExecutor;
import com.daquv.quviagent.workspace.SessionWorkspaceService;

/**
 * invariant — the capabilities list exactly the orchestrators that can stand now, with the deployment's default among them; the
 * default falls to the first that stands when the named one does not, and an orchestrator is found by its contract name or by
 * the id a session record holds.
 *
 * Rule: AGH-C17, AGH-C16
 */
class OrchestratorAdaptersTest {

    private static OrchestratorAdapter adapter(String id) {
        return new OrchestratorAdapter() {
            @Override
            public String id() {
                return id;
            }

            @Override
            public Capabilities capabilities() {
                return new Capabilities(true, true, true, false, false, false, false, false, false, false, null);
            }

            @Override
            public OrchestratorSession open(OpenRequest request) {
                throw new UnsupportedOperationException();
            }
        };
    }

    private final OrchestratorAdapter nativeLoop = adapter("nativeloop");
    private final OrchestratorAdapter claude = adapter("claude");
    private final OrchestratorAdapter codex = adapter("codex");

    @Test
    void onlyWhatStandsIsListedAndTheDefaultIsOneOfThem() {
        OrchestratorAdapters adapters = new OrchestratorAdapters(List.of(nativeLoop, claude, codex), "claude",
                a -> a != claude);

        assertThat(adapters.available()).containsExactly(nativeLoop, codex);
        assertThat(adapters.defaultAdapter()).contains(nativeLoop);
        assertThat(adapters.stands(claude)).isFalse();
    }

    @Test
    void theNamedDefaultIsKeptWhileItStands() {
        OrchestratorAdapters adapters = new OrchestratorAdapters(List.of(nativeLoop, claude, codex), "codex", a -> true);

        assertThat(adapters.defaultAdapter()).contains(codex);
    }

    @Test
    void withNothingStandingThereIsNoDefault() {
        OrchestratorAdapters adapters = new OrchestratorAdapters(List.of(nativeLoop), "native", a -> false);

        assertThat(adapters.available()).isEmpty();
        assertThat(adapters.defaultAdapter()).isEmpty();
    }

    @Test
    void anOrchestratorIsFoundByItsContractNameOrItsRecordedId() {
        OrchestratorAdapters adapters = new OrchestratorAdapters(List.of(nativeLoop, claude), "native", a -> true);

        assertThat(adapters.find("native")).contains(nativeLoop);
        assertThat(adapters.find("nativeloop")).contains(nativeLoop);
        assertThat(adapters.find("claude")).contains(claude);
        assertThat(adapters.find("codex")).isEmpty();
    }

    @Test
    void theCapabilitiesCarryTheListUnderContractNames(@TempDir Path root) {
        OrchestratorAdapters adapters = new OrchestratorAdapters(List.of(nativeLoop, claude, codex), "native",
                a -> a != codex);
        ServerCapabilities caps = SessionCapabilities.of(adapters, "m",
                new InterpreterExecutor(SessionWorkspaceService.at(root, 1 << 20, 7)), false, null, null, null, null, Long.MAX_VALUE, false, 0);

        assertThat(caps.orchestrator().adapter()).isEqualTo("native");
        assertThat(caps.orchestrator().available()).extracting(ServerCapabilities.Available::adapter)
                .containsExactly("native", "claude");
    }
}
