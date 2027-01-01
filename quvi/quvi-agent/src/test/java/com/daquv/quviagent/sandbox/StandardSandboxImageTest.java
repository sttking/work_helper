package com.daquv.quviagent.sandbox;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.Test;

/**
 * invariant — the standard sandbox image is the minimum every deployment shares: it bakes no language toolchain and names no
 * company, so what a deployment's code work needs comes from a sandbox profile's image the deployer built.
 *
 * Rule: SBX-I15
 */
class StandardSandboxImageTest {

    @Test
    void theStandardImageBakesNoJvmOrGoToolchainAndNamesNoCompany() throws IOException {
        List<String> instructions = Files.readAllLines(Path.of("sandbox", "Dockerfile")).stream()
                .filter(l -> !l.stripLeading().startsWith("#")).map(l -> l.toLowerCase(Locale.ROOT)).toList();
        String text = String.join("\n", instructions);

        for (String toolchain : new String[] {"jdk", "jre", "maven", "mvn", "gradle", "golang", "uv "}) {
            assertThat(text).as("toolchain " + toolchain).doesNotContain(toolchain);
        }
        // the one reference to a company in the file is the registry path the image itself is published under
        assertThat(text.replace("ghcr.io/daquv-core", "")).doesNotContain("daquv");
    }
}
