package com.daquv.quviagent.adapter.claude;

import com.daquv.quviagent.adapter.PoolCredentials;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.LeaseOutcome;

/**
 * invariant — a conversation keeps the account it first took, even across a restart, and takes another only when it gives
 * the account back as limited; an account that was limited is not handed out again until it has been held out for its time.
 *
 * Rule: AGH-C12
 */
class ClaudePoolCredentialsTest {

    private static final Path A = Path.of("/pool/a");
    private static final Path B = Path.of("/pool/b");
    private static final List<PoolCredentials.Account> ACCOUNTS = List.of(
            new PoolCredentials.Account("a", A), new PoolCredentials.Account("b", B));
    private static final Duration HOLD = Duration.ofHours(1);

    private final Map<String, String> pinned = new HashMap<>();
    private final PoolCredentials.Pins pins = new PoolCredentials.Pins() {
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
    private final AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-17T00:00:00Z"));
    private final Clock clock = new Clock() {
        @Override
        public java.time.ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now.get();
        }
    };

    private ClaudePoolCredentials pool() {
        return new ClaudePoolCredentials(ACCOUNTS, pins, clock, HOLD);
    }

    private static Path dir(Lease lease) {
        return ((ClaudeLease.ConfigDir) lease).dir();
    }

    @Test
    void conversationsAreSpreadOverTheAccountsAndEachKeepsItsOwn() {
        ClaudePoolCredentials pool = pool();
        Path first = dir(pool.acquire("p1", "s1"));
        Path second = dir(pool.acquire("p2", "s2"));
        assertThat(List.of(first, second)).containsExactlyInAnyOrder(A, B);
        assertThat(dir(pool.acquire("p1", "s1"))).as("the same conversation, the same account").isEqualTo(first);
    }

    @Test
    void aRestartedPoolReadsTheConversationsAccountFromThePins() {
        Path first = dir(pool().acquire("p1", "s1"));
        pool().acquire("p2", "s2");
        assertThat(dir(pool().acquire("p1", "s1"))).isEqualTo(first);
    }

    @Test
    void aLimitedLeaseMovesTheConversationToAnotherAccountAndTheOldOneIsHeldOut() {
        ClaudePoolCredentials pool = pool();
        Lease lease = pool.acquire("p1", "s1");
        Path limited = dir(lease);
        pool.release(lease, LeaseOutcome.LIMITED);

        Path moved = dir(pool.acquire("p1", "s1"));
        assertThat(moved).isNotEqualTo(limited);
        assertThat(pinned.get("s1")).isEqualTo(moved.getFileName().toString());
        assertThat(dir(pool.acquire("p9", "s9"))).as("a new conversation is not put on the limited one").isEqualTo(moved);
    }

    @Test
    void aDoneLeaseKeepsTheConversationsAccount() {
        ClaudePoolCredentials pool = pool();
        Lease lease = pool.acquire("p1", "s1");
        pool.release(lease, LeaseOutcome.DONE);
        assertThat(dir(pool.acquire("p1", "s1"))).isEqualTo(dir(lease));
    }

    @Test
    void anAccountComesBackWhenItsHoldEnds() {
        ClaudePoolCredentials pool = pool();
        Lease lease = pool.acquire("p1", "s1");
        Path limited = dir(lease);
        pool.release(lease, LeaseOutcome.LIMITED);
        now.set(now.get().plus(HOLD).plusSeconds(1));
        Path a = dir(pool.acquire("p2", "s2"));
        Path b = dir(pool.acquire("p3", "s3"));
        assertThat(List.of(a, b)).contains(limited);
    }

    @Test
    void whenEveryAccountIsLimitedTheOneThatComesBackFirstIsHandedOut() {
        ClaudePoolCredentials pool = pool();
        Lease first = pool.acquire("p1", "s1");
        pool.release(first, LeaseOutcome.LIMITED);
        now.set(now.get().plusSeconds(60));
        Lease second = pool.acquire("p2", "s2");
        pool.release(second, LeaseOutcome.LIMITED);
        assertThat(dir(pool.acquire("p3", "s3"))).isEqualTo(dir(first));
    }

    @Test
    void aPinnedAccountThatLeftThePoolIsReplaced() {
        pinned.put("s1", "gone");
        assertThat(dir(pool().acquire("p1", "s1"))).isIn(A, B);
        assertThat(pinned.get("s1")).isIn("a", "b");
    }

    @Test
    void aPoolNeedsDistinctNamedAccounts() {
        assertThatThrownBy(() -> new ClaudePoolCredentials(List.of(), pins, clock, HOLD))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ClaudePoolCredentials(List.of(new PoolCredentials.Account("a", A),
                new PoolCredentials.Account("a", B)), pins, clock, HOLD))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("겹친다");
    }
}
