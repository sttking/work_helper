package com.daquv.quviagent.adapter.claude;

import com.daquv.quviagent.adapter.PoolCredentials;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * boundary — a quota stop on a turn goes through the Claude adapter to the pool as a limited lease: the account that stopped
 * is held out and the same conversation, opened again, runs on the other account.
 *
 * Rule: AGH-C12
 */
class ClaudePoolAdapterTest {

    @Test
    void aQuotaStopMovesTheConversationToTheOtherAccountOnItsNextOpen() throws Exception {
        Map<String, String> pinned = new HashMap<>();
        PoolCredentials.Pins pins = new PoolCredentials.Pins() {
            @Override
            public Optional<String> find(String sessionId) {
                return Optional.ofNullable(pinned.get(sessionId));
            }

            @Override
            public void pin(String sessionId, String account) {
                pinned.put(sessionId, account);
            }

            @Override
            public void unpin(String sessionId) {
                pinned.remove(sessionId);
            }
        };
        Path a = Path.of("/pool/a");
        Path b = Path.of("/pool/b");
        ClaudePoolCredentials pool = new ClaudePoolCredentials(List.of(new PoolCredentials.Account("a", a),
                new PoolCredentials.Account("b", b)), pins, Clock.systemUTC(), Duration.ofHours(1));

        ScenarioRunner stopped = new ScenarioRunner(pool, Map.of("PATH", "/usr/bin"), () -> "t");
        stopped.run(WireScenarios.read("turn-limit-quota"));
        String firstDir = stopped.launcher.specs.get(0).env().get("CLAUDE_CONFIG_DIR");

        ScenarioRunner again = new ScenarioRunner(pool, Map.of("PATH", "/usr/bin"), () -> "t");
        again.run(WireScenarios.read("turn-join").subList(0, 2));
        String nextDir = again.launcher.specs.get(0).env().get("CLAUDE_CONFIG_DIR");

        assertThat(List.of(a.toString(), b.toString())).contains(firstDir, nextDir);
        assertThat(nextDir).isNotEqualTo(firstDir);
    }
}
