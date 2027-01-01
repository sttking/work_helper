package com.daquv.quviagent.adapter.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * boundary — an adapter built on a source of settings reads it each time a session opens, so a value an administrator saved reaches
 * the next session without a restart, and a source that gives nothing leaves the product defaults.
 *
 * Rule: AGH-I38
 */
class CodexAdapterSettingsSourceTest {

    private static final CodexLease LEASE = new CodexLease(Path.of("/tmp/codex-home"));

    private static CodexAdapter adapter(AtomicReference<CodexSettings> source) {
        return new CodexAdapter(source::get, null, name -> "value-of-" + name);
    }

    @Test
    void theEnvironmentFollowsTheSettingsOfTheMomentAndNotThoseOfTheBuild() {
        AtomicReference<CodexSettings> source = new AtomicReference<>(CodexSettings.DEFAULT);
        CodexAdapter adapter = adapter(source);
        assertThat(adapter.environmentFor(LEASE)).containsEntry("PATH", "value-of-PATH").doesNotContainKey("EXTRA");

        source.set(new CodexSettings(null, null, "gpt-5", "low", null, null, List.of("EXTRA")));

        assertThat(adapter.environmentFor(LEASE)).containsEntry("EXTRA", "value-of-EXTRA").doesNotContainKey("PATH");
    }

    @Test
    void aSourceThatGivesNothingLeavesTheProductDefaults() {
        AtomicReference<CodexSettings> source = new AtomicReference<>();

        assertThat(adapter(source).environmentFor(LEASE)).containsEntry("PATH", "value-of-PATH")
                .containsEntry("CODEX_HOME", "/tmp/codex-home");
    }

    @Test
    void anAdapterBuiltOnOneSettingsValueKeepsThatValue() {
        CodexSettings fixed = new CodexSettings(null, null, null, null, null, null, List.of("ONLY"));
        CodexAdapter adapter = new CodexAdapter(fixed, null, name -> "value-of-" + name);

        assertThat(adapter.environmentFor(LEASE)).containsEntry("ONLY", "value-of-ONLY").doesNotContainKey("PATH");
    }
}
