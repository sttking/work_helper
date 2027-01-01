package com.daquv.quviagent.adapter.process;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * invariant — what the log says of an ended session process is its exit code, the signal and the lines whose writer and form are
 * known; of any other line only that there was one, since an orchestrator writes the conversation and tokens on the same stream.
 *
 * Rule: AGH-C10a
 */
class ProcessEndTest {

    private static String described(String script) throws Exception {
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sh")));
        try (SessionProcess p = LocalSessionProcess.start(new ProcessSpec(List.of("/bin/sh", "-c", script), Map.of(), null))) {
            return ProcessEnd.describe(p, Duration.ofSeconds(5));
        }
    }

    @Test
    void aProcessEndedByASignalIsToldBySignalAndCode() throws Exception {
        assertThat(described("kill -9 $$")).isEqualTo("exit=137 (SIGKILL) stderr=[]");
        assertThat(described("exit 3")).isEqualTo("exit=3 stderr=[]");
    }

    @Test
    void theChannelsOwnLinesAndTheContainerRuntimesAreKept() throws Exception {
        assertThat(described("echo '[session-channel] the channel got SIGTERM' >&2; echo 'Error response from daemon: container x is not running' >&2; exit 1"))
                .isEqualTo("exit=1 stderr=[the channel got SIGTERM, Error response from daemon: container x is not running]");
    }

    @Test
    void whatAnOrchestratorWritesIsCutToItsKindOrOnlyCounted() {
        String told = new ProcessEnd(101, List.of(
                "2026-12-28T05:52:43.1Z ERROR codex_core::client: request failed: SAID-BY-THE-PERSON",
                "thread 'main' panicked at core/src/lib.rs:12:5: SAID-BY-THE-PERSON",
                "thread 'main' panicked at 'SAID-BY-THE-PERSON', core/src/lib.rs:12:5",
                "TypeError: SAID-BY-THE-PERSON is not a function",
                "SAID-BY-THE-PERSON",
                "Authorization: Bearer qrt1.TURN-SECRET")).describe();

        assertThat(told).isEqualTo("exit=101 stderr=[2026-12-28T05:52:43.1Z ERROR codex_core::client, "
                + "thread 'main' panicked at core/src/lib.rs:12:5, thread 'main' panicked at, TypeError] and 2 lines not shown");
    }

    @Test
    void aSecretInALineThatIsKeptIsMasked() {
        assertThat(new ProcessEnd(1, List.of("error during connect: https://user:pass-word@docker:2376 token=abcdef")).describe())
                .doesNotContain("pass-word").doesNotContain("abcdef");
    }

    @Test
    void aProcessThatClosedItsOutputAndGoesOnIsNotSaidToHaveEnded() throws Exception {
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/bin/sleep")));
        try (SessionProcess p = LocalSessionProcess.start(new ProcessSpec(List.of("/bin/sleep", "30"), Map.of(), null))) {
            assertThat(p.end()).isEmpty();
            assertThat(ProcessEnd.describe(p, Duration.ofMillis(50))).startsWith("exit=unknown");
        }
    }
}
