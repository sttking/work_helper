package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

/**
 * boundary — an adapter built on a source of settings reads it each time a session opens, so a value an administrator saved reaches
 * the next session without a restart, and a source that gives nothing leaves the product defaults.
 *
 * Rule: AGH-I38
 */
class ClaudeAdapterSettingsSourceTest {

    private static final ClaudeLease LEASE = new ClaudeLease.ConfigDir(Path.of("/tmp/claude-lease"));

    private static ClaudeAdapter adapter(AtomicReference<ClaudeSettings> source) {
        return new ClaudeAdapter(source::get, null, Clock.systemUTC(), name -> "value-of-" + name);
    }

    @Test
    void theEnvironmentFollowsTheSettingsOfTheMomentAndNotThoseOfTheBuild() {
        AtomicReference<ClaudeSettings> source = new AtomicReference<>(ClaudeSettings.DEFAULT);
        ClaudeAdapter adapter = adapter(source);
        assertThat(adapter.environmentFor(LEASE, "s1")).containsEntry("PATH", "value-of-PATH")
                .doesNotContainKey("EXTRA");

        source.set(new ClaudeSettings(null, null, null, "sonnet", "low", null, null, List.of("EXTRA")));

        assertThat(adapter.environmentFor(LEASE, "s1")).containsEntry("EXTRA", "value-of-EXTRA")
                .doesNotContainKey("PATH");
    }

    @Test
    void aSourceThatGivesNothingLeavesTheProductDefaults() {
        AtomicReference<ClaudeSettings> source = new AtomicReference<>();

        Map<String, String> env = adapter(source).environmentFor(LEASE, "s1");

        assertThat(env).containsEntry("PATH", "value-of-PATH");
        assertThat(env.get("QUVI_SIDECAR_SOCKET")).startsWith(ClaudeSettings.DEFAULT.stateDir().toString());
    }

    @Test
    void anAdapterBuiltOnOneSettingsValueKeepsThatValue() {
        ClaudeSettings fixed = new ClaudeSettings(null, null, null, null, null, null, null, List.of("ONLY"));
        ClaudeAdapter adapter = new ClaudeAdapter(fixed, null, Clock.systemUTC(), name -> "value-of-" + name);

        assertThat(adapter.environmentFor(LEASE, "s1")).containsEntry("ONLY", "value-of-ONLY")
                .doesNotContainKey("PATH");
    }
}
