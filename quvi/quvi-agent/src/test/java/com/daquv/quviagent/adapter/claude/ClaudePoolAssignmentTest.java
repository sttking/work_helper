package com.daquv.quviagent.adapter.claude;

import com.daquv.quviagent.adapter.PoolCredentials;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import com.daquv.quviagent.adapter.Lease;
import com.daquv.quviagent.adapter.LeaseOutcome;

/**
 * invariant — the pool hands a new conversation only an account that is signed in, not paused and not held for a limit; a
 * conversation stays on its account until that account cannot be used and another can, and then takes its Claude record
 * along; an account that is given back as limited is held in the book.
 *
 * Rule: AGH-C12, AGH-A8
 */
class ClaudePoolAssignmentTest {

    private static final Instant NOW = Instant.parse("2026-12-19T00:00:00Z");

    @TempDir
    Path dir;

    private final Map<String, String> pinned = new HashMap<>();
    private final List<PoolCredentials.Entry> entries = new ArrayList<>();
    private final Map<String, Instant> held = new HashMap<>();
    private ClaudePoolCredentials pool;

    @BeforeEach
    void pool() {
        PoolCredentials.Book book = new PoolCredentials.Book() {
            @Override
            public List<PoolCredentials.Entry> accounts() {
                return List.copyOf(entries);
            }

            @Override
            public void hold(String name, Instant until) {
                held.put(name, until);
            }
        };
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
        pool = new ClaudePoolCredentials(book, pins, Clock.fixed(NOW, ZoneOffset.UTC), Duration.ofHours(1));
    }

    private PoolCredentials.Entry entry(String name, boolean signedIn, boolean paused, Instant limitedUntil) {
        PoolCredentials.Entry e = new PoolCredentials.Entry(name, dir.resolve(name), "tok-" + name, signedIn,
                paused, limitedUntil);
        entries.add(e);
        return e;
    }

    private static String dirOf(Lease lease) {
        return ((ClaudeLease.ConfigDir) lease).dir().getFileName().toString();
    }

    @Test
    void aNewConversationNeverGetsASignedOutPausedOrLimitedAccount() {
        entry("out", false, false, null);
        entry("paused", true, true, null);
        entry("limited", true, false, NOW.plusSeconds(600));
        entry("good", true, false, null);

        for (int i = 0; i < 6; i++) {
            assertThat(dirOf(pool.acquire("p", "s" + i))).isEqualTo("good");
        }
    }

    @Test
    void withEveryAccountLimitedTheOneThatComesBackFirstIsHandedOut() {
        entry("late", true, false, NOW.plusSeconds(7200));
        entry("soon", true, false, NOW.plusSeconds(60));

        assertThat(dirOf(pool.acquire("p", "s"))).isEqualTo("soon");
    }

    @Test
    void withNothingToHandOutTheConversationIsToldSoInsteadOfGettingNothing() {
        entry("out", false, false, null);
        entry("paused", true, true, null);

        assertThatThrownBy(() -> pool.acquire("p", "s")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void aTokenRidesTheLeaseAndIsNotPrinted() {
        entry("good", true, false, null);

        Lease lease = pool.acquire("p", "s");

        assertThat(((ClaudeLease.ConfigDir) lease).token()).isEqualTo("tok-good");
        assertThat(lease.toString()).doesNotContain("tok-good");
    }

    @Test
    void aConversationOnAPausedAccountMovesWithItsRecordAndOneWithNowhereToGoStays() throws IOException {
        PoolCredentials.Entry a = entry("a", true, false, null);
        entry("b", true, false, null);
        pinned.put("s", "a");
        Files.createDirectories(a.dir().resolve("projects/-work"));
        Files.writeString(a.dir().resolve("projects/-work/rec.jsonl"), "x");
        entries.set(0, new PoolCredentials.Entry("a", a.dir(), a.token(), true, true, null));

        assertThat(dirOf(pool.acquire("p", "s", "rec"))).isEqualTo("b");
        assertThat(pinned.get("s")).isEqualTo("b");
        assertThat(Files.readString(dir.resolve("b/projects/-work/rec.jsonl"))).isEqualTo("x");

        entries.set(1, new PoolCredentials.Entry("b", dir.resolve("b"), "t", true, true, null));
        pinned.put("t", "a");
        assertThat(dirOf(pool.acquire("p", "t", "rec"))).as("both paused: nowhere to go").isEqualTo("a");
    }

    @Test
    void aPinnedConversationStaysOnAnAccountThatCanStillBeUsed() {
        entry("a", true, false, null);
        entry("b", true, false, null);
        pinned.put("s", "b");

        for (int i = 0; i < 4; i++) {
            assertThat(dirOf(pool.acquire("p", "s"))).isEqualTo("b");
        }
    }

    @Test
    void anAccountGivenBackAsLimitedIsHeldInTheBookAndTheConversationMovesAtItsNextLease() throws IOException {
        entry("a", true, false, null);
        entry("b", true, false, null);
        pinned.put("s", "a");
        Lease lease = pool.acquire("p", "s");

        pool.release(lease, LeaseOutcome.LIMITED);

        assertThat(held).containsEntry("a", NOW.plus(Duration.ofHours(1)));
        assertThat(pinned).as("the pin stays so the next lease moves the record along").containsEntry("s", "a");
    }

    @Test
    void thePoolStandsOnlyWhileAnAccountIsSignedInAndNotPaused() {
        assertThat(pool.standing()).isFalse();
        entry("out", false, false, null);
        entry("paused", true, true, null);
        assertThat(pool.standing()).isFalse();
        entry("limited", true, false, NOW.plusSeconds(600));
        assertThat(pool.standing()).as("a limited account still comes back, so the pool stands").isTrue();
    }

    private ClaudePoolCredentials.Entry used(String name, Integer util, Instant reset) {
        ClaudePoolCredentials.Entry e = new ClaudePoolCredentials.Entry(name, dir.resolve(name), null, true, false, null, util,
                reset);
        entries.add(e);
        return e;
    }

    @Test
    void aNewConversationTakesTheAccountWhoseWindowEndsFirstBelowTheNearlyFullLine() {
        used("far", 40, NOW.plusSeconds(6 * 86400));
        used("near", 70, NOW.plusSeconds(86400));
        used("full", 99, NOW.plusSeconds(3600));

        assertThat(dirOf(pool.acquire("p", "s1"))).isEqualTo("near");
        assertThat(dirOf(pool.acquire("p", "s2"))).as("it stays the first choice until it is full").isEqualTo("near");
    }

    @Test
    void anAccountWithNoReadingComesAfterTheKnownOnesAndANearlyFullOneOnlyWhenNothingElseIsLeft() {
        used("full", 98, NOW.plusSeconds(3600));
        entry("unknown", true, false, null);
        used("known", 60, NOW.plusSeconds(86400));

        assertThat(dirOf(pool.acquire("p", "a"))).isEqualTo("known");
        entries.removeIf(e -> e.name().equals("known"));
        assertThat(dirOf(pool.acquire("p", "b"))).isEqualTo("unknown");
        entries.removeIf(e -> e.name().equals("unknown"));
        assertThat(dirOf(pool.acquire("p", "c"))).isEqualTo("full");
    }

    @Test
    void aWindowThatIsFullIsHeldOutUntilItsResetLikeALimit() {
        used("done", 100, NOW.plusSeconds(3600));
        entries.set(0, new ClaudePoolCredentials.Entry("done", dir.resolve("done"), null, true, false, NOW.plusSeconds(3600),
                100, NOW.plusSeconds(3600)));
        used("room", 50, NOW.plusSeconds(86400));

        assertThat(dirOf(pool.acquire("p", "s"))).isEqualTo("room");
    }

    private void usedFive(String name, Integer five, Integer seven, Instant reset) {
        entries.add(new ClaudePoolCredentials.Entry(name, dir.resolve(name), null, true, false, null, seven, reset, five));
    }

    @Test
    void amongWindowsThatEndTogetherTheLowerFiveHourUsageIsTakenFirst() {
        usedFive("busy", 80, 10, NOW.plusSeconds(86400));
        usedFive("calm", 20, 60, NOW.plusSeconds(86400));

        assertThat(dirOf(pool.acquire("p", "s"))).isEqualTo("calm");
    }

    @Test
    void theResetARefusalNamesReplacesTheGuessedHoldWhicheverComesFirst() {
        entry("a", true, false, NOW.plus(Duration.ofHours(1)));

        pool.heldUntil("a", NOW.plusSeconds(600));

        assertThat(held).containsEntry("a", NOW.plusSeconds(600));
    }

    @Test
    void aHoldFartherThanAGuessIsNotShortenedAndAPastResetHoldsNothing() {
        entry("a", true, false, NOW.plus(Duration.ofDays(2)));

        pool.heldUntil("a", NOW.plusSeconds(600));
        pool.heldUntil("a", NOW.minusSeconds(1));

        assertThat(held).isEmpty();
    }

    @Test
    void anAccountAlreadyHeldUntilAResetKeepsItWhenItsLeaseComesBackLimited() {
        entry("a", true, false, null);
        Lease lease = pool.acquire("p", "s");
        entries.set(0, new PoolCredentials.Entry("a", dir.resolve("a"), "tok-a", true, false, NOW.plusSeconds(600)));

        pool.release(lease, LeaseOutcome.LIMITED);

        assertThat(held).isEmpty();
    }
}
