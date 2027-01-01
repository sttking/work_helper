package com.daquv.quviagent.adapter.codex;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.LeaseOutcome;
import com.daquv.quviagent.adapter.PoolCredentials;

/**
 * invariant — the Codex pool hands a conversation a Codex home (never a Claude lease), keeps it on the account it first took,
 * moves it with its rollout when that account is paused, and gives an account back as limited so the next conversation takes
 * the other one.
 *
 * Rule: AGH-C12, AGH-I32
 */
class CodexPoolTest {

    private static final Instant NOW = Instant.parse("2026-12-19T00:00:00Z");

    @TempDir
    Path dir;

    private final Map<String, String> pinned = new HashMap<>();
    private final Map<String, Instant> held = new HashMap<>();

    private PoolCredentials pool(List<PoolCredentials.Entry> entries) {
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
        PoolCredentials.Book book = new PoolCredentials.Book() {
            @Override
            public List<PoolCredentials.Entry> accounts() {
                return entries;
            }

            @Override
            public void hold(String name, Instant until) {
                held.put(name, until);
            }
        };
        return new CodexPoolCredentials(book, pins, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofHours(1));
    }

    private PoolCredentials.Entry entry(String name, boolean paused) {
        return new PoolCredentials.Entry(name, dir.resolve(name), null, true, paused, null);
    }

    @Test
    void theLeaseIsACodexHomeOfTheAccountAndStaysWithTheConversation() {
        PoolCredentials pool = pool(List.of(entry("a", false), entry("b", false)));

        Lease first = pool.acquire("p", "s");

        assertThat(first).isInstanceOf(CodexLease.class);
        String home = ((CodexLease) first).home().getFileName().toString();
        assertThat(((CodexLease) pool.acquire("p", "s")).home().getFileName().toString()).isEqualTo(home);
    }

    @Test
    void aPausedAccountsConversationMovesWithItsRolloutAndALimitedLeaseIsHeld() throws IOException {
        PoolCredentials.Entry a = entry("a", true);
        PoolCredentials pool = pool(List.of(a, entry("b", false)));
        pinned.put("s", "a");
        Path rollout = a.dir().resolve("sessions/2026/12/19/rollout-2026-12-19T00-00-00-thr-9.jsonl");
        Files.createDirectories(rollout.getParent());
        Files.writeString(rollout, "{}");

        Lease moved = pool.acquire("p", "s", "thr-9");

        assertThat(((CodexLease) moved).home().getFileName().toString()).isEqualTo("b");
        assertThat(dir.resolve("b/sessions/2026/12/19/rollout-2026-12-19T00-00-00-thr-9.jsonl")).exists();
        pool.release(moved, LeaseOutcome.LIMITED);
        assertThat(held).containsEntry("b", NOW.plus(Duration.ofHours(1)));
        assertThat(pinned).as("the pin stays; the next lease moves the rollout").containsEntry("s", "b");
    }
}
