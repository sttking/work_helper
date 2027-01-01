package com.daquv.quviagent.adapter.process;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** boundary — the channel to a process on this machine: lines in, lines out, and an environment that is only what it was given. */
class LocalSessionProcessTest {

    @BeforeEach
    void posixOnly() {
        Assumptions.assumeTrue(Files.isExecutable(Path.of("/usr/bin/env")) && Files.isExecutable(Path.of("/bin/cat")));
    }

    @Test
    void aLineWrittenComesBackAsALineRead() throws Exception {
        try (SessionProcess p = LocalSessionProcess.start(new ProcessSpec(List.of("/bin/cat"), Map.of(), null))) {
            p.writeLine("{\"op\":\"say\",\"text\":\"héllo\"}");
            p.writeLine("second");
            assertThat(p.readLine()).isEqualTo("{\"op\":\"say\",\"text\":\"héllo\"}");
            assertThat(p.readLine()).isEqualTo("second");
        }
    }

    @Test
    void theProcessSeesTheEnvironmentItWasGivenAndNothingOfTheStartersOwn() throws Exception {
        try (SessionProcess p = LocalSessionProcess.start(
                new ProcessSpec(List.of("/usr/bin/env"), Map.of("ONLY_THIS", "value"), null))) {
            List<String> seen = new ArrayList<>();
            for (String line = p.readLine(); line != null; line = p.readLine()) {
                seen.add(line);
            }
            assertThat(seen).containsExactly("ONLY_THIS=value");
        }
    }

    @Test
    void readingEndsWithNullWhenTheProcessEnds() throws Exception {
        try (SessionProcess p = LocalSessionProcess.start(new ProcessSpec(List.of("/bin/cat"), Map.of(), null))) {
            p.writeLine("last");
            assertThat(p.readLine()).isEqualTo("last");
            p.destroy();
            assertThat(p.waitForExit(Duration.ofSeconds(5))).isTrue();
            assertThat(p.readLine()).isNull();
            p.destroy();
        }
    }

    @Test
    void theSpecNeverPrintsAnEnvironmentValue() {
        ProcessSpec spec = new ProcessSpec(List.of("node", "attach.js"), Map.of("CLAUDE_CODE_OAUTH_TOKEN", "secret-value"), null);
        assertThat(spec.toString()).contains("CLAUDE_CODE_OAUTH_TOKEN").doesNotContain("secret-value");
    }
}
