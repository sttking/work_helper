package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * incident — 2026-12-24, {@code ssh} did not start in the orchestrator's container: the shims name {@code /usr/bin/node} and that
 * image's node was only under {@code /usr/local/bin}.
 */
class RemoteShimInterpreterTest {

    @Test
    void theOrchestratorImageHasNodeWhereTheShimsNameIt() throws IOException {
        String dockerfile = Files.readString(Path.of("orchestrator", "Dockerfile"));

        for (String shim : List.of("ssh.mjs", "scp.mjs", "secret.mjs")) {
            String first = Files.readAllLines(Path.of("sandbox", "remote-shim", shim)).get(0);
            String interpreter = first.substring(2).split(" ")[0];

            assertThat(dockerfile).as(shim).containsPattern("ln -s \\S+/node " + interpreter + "\\s");
        }
    }
}
