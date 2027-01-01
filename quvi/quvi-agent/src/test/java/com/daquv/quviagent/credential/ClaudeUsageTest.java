package com.daquv.quviagent.credential;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.stream.Collectors;

import javax.net.ssl.SSLSession;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.adapter.PoolCredentials;
import com.daquv.quviagent.adapter.claude.ClaudeUsageProbe;
import com.daquv.quviagent.atrest.AtRestCipher;
import com.daquv.quviagent.store.SessionStore;
import com.daquv.quviagent.usage.AccountUsageHistory;

/**
 * invariant — a Claude account's 7-day window is read for the pool and the screen: a full window holds the account out of the
 * pool until its reset, a nearly full one is last choice, an account that cannot be read has no value (an old reading never
 * reads as room), and the email the profile names is written to the account.
 *
 * Rule: AGH-C12, AGH-I33, AGH-I34
 */
@SpringBootTest
class ClaudeUsageTest {

    private static final Instant NOW = Instant.parse("2026-12-19T00:00:00Z");

    @Autowired
    private QuringClaudeAccountRepository repository;
    @Autowired
    private AtRestCipher cipher;
    @Autowired
    private SessionStore store;
    @Autowired
    private TransactionTemplate tx;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private AccountUsageHistory history;

    private OrchestratorAccounts accounts;
    private Clock clock;

    @BeforeEach
    void fresh() throws IOException {
        jdbc.update("DELETE FROM quring_claude_account");
        jdbc.update("DELETE FROM quring_account_usage");
        clock = Clock.fixed(NOW, ZoneOffset.UTC);
        accounts = new OrchestratorAccounts(repository, cipher, store, tx, clock, Files.createTempDirectory("usage"), history);
    }

    /** 토큰마다 다른 사용률을 내는 가짜 — 두 계정을 따로 읽는다. */
    private ClaudeUsage usageByToken(Map<String, String> utilByToken, Clock at) {
        return usageByToken(utilByToken, at, Runnable::run);
    }

    private ClaudeUsage usageByToken(Map<String, String> utilByToken, Clock at, Executor moves) {
        ClaudeUsageProbe.Http http = request -> {
            boolean profile = request.uri().getPath().contains("profile");
            String token = request.headers().firstValue("Authorization").orElse("").replace("Bearer ", "");
            return new Reply(request, 200, profile ? Map.of() : Map.of("anthropic-ratelimit-unified-7d-utilization",
                    utilByToken.get(token), "anthropic-ratelimit-unified-7d-reset",
                    Long.toString(NOW.plusSeconds(86400).getEpochSecond())), "");
        };
        ClaudeUsage usage = new ClaudeUsage(accounts, http, Duration.ofSeconds(5), at, true, moves);
        accounts.usage(usage::of);
        return usage;
    }

    private ClaudeUsage usage(Map<String, String> headers, int status, Clock at) {
        ClaudeUsageProbe.Http http = request -> new Reply(request, request.uri().getPath().contains("profile") ? 200 : status,
                request.uri().getPath().contains("profile") ? Map.of() : headers,
                request.uri().getPath().contains("profile") ? "{\"account\":{\"email\":\"a@example.com\"}}" : "");
        ClaudeUsage usage = new ClaudeUsage(accounts, http, Duration.ofSeconds(5), at, true);
        accounts.usage(usage::of);
        return usage;
    }

    @Test
    void aFullWindowHoldsTheAccountOutUntilItsResetAndShowsOnTheScreen() {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "a", "tok");
        long reset = NOW.plusSeconds(7200).getEpochSecond();
        ClaudeUsage usage = usage(Map.of("anthropic-ratelimit-unified-7d-utilization", "1.0",
                "anthropic-ratelimit-unified-7d-reset", Long.toString(reset)), 429, clock);

        usage.poll();

        PoolCredentials.Entry entry = accounts.book(OrchestratorAccounts.Kind.CLAUDE).accounts().get(0);
        assertThat(entry.sevenDayUtil()).isEqualTo(100);
        assertThat(entry.assignableAt(NOW)).isFalse();
        assertThat(entry.limitedUntil()).isEqualTo(Instant.ofEpochSecond(reset));
        assertThat(entry.assignableAt(Instant.ofEpochSecond(reset).plusSeconds(1))).isTrue();
        assertThat(accounts.list(OrchestratorAccounts.Kind.CLAUDE).get(0).sevenDayUtil()).isEqualTo(100);
        assertThat(accounts.list(OrchestratorAccounts.Kind.CLAUDE).get(0).email()).isEqualTo("a@example.com");
        assertThat(jdbc.queryForList("SELECT window_nm || ' ' || used_percent FROM quring_account_usage", String.class))
                .containsExactly("seven_day 100");
    }

    @Test
    void anAccountThatCannotBeReadHasNoValueAndAnOldReadingIsDropped() {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "a", "tok");
        ClaudeUsage ok = usage(Map.of("anthropic-ratelimit-unified-7d-utilization", "0.4"), 200, clock);
        ok.poll();
        assertThat(ok.of("a")).isPresent();

        Clock later = Clock.fixed(NOW.plus(Duration.ofMinutes(4)), ZoneOffset.UTC);
        ClaudeUsage stale = new ClaudeUsage(accounts, request -> new Reply(request, 401, Map.of(), ""), Duration.ofSeconds(5),
                later, true);
        assertThat(ok.of("a")).isPresent();
        assertThat(new ClaudeUsage(accounts, request -> new Reply(request, 401, Map.of(), ""), Duration.ofSeconds(5), later,
                true).of("a")).isEmpty();
        stale.poll();
        assertThat(stale.of("a")).as("a refused read is no reading").isEmpty();
    }

    @Test
    void aFullFiveHourWindowHoldsTheAccountOutUntilItsResetEvenWhenTheNextReadFails() {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "a", "tok");
        Instant reset = NOW.plusSeconds(3600);
        usage(Map.of("anthropic-ratelimit-unified-5h-utilization", "1.0",
                "anthropic-ratelimit-unified-5h-reset", Long.toString(reset.getEpochSecond())), 429, clock).poll();
        usage(Map.of(), 500, clock).poll();

        PoolCredentials.Entry entry = accounts.book(OrchestratorAccounts.Kind.CLAUDE).accounts().get(0);
        assertThat(entry.limitedUntil()).isEqualTo(reset);
        assertThat(entry.assignableAt(NOW)).isFalse();
        assertThat(entry.assignableAt(reset.plusSeconds(1))).isTrue();
        assertThat(accounts.list(OrchestratorAccounts.Kind.CLAUDE).get(0).limitedUntil()).isEqualTo(reset);
    }

    @Test
    void aRejectedStatusHoldsUntilTheFiveHourResetAndTheLaterOfTwoFullWindowsWins() {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "a", "tok");
        Instant five = NOW.plusSeconds(3600);
        Instant seven = NOW.plusSeconds(86400);
        usage(Map.of("anthropic-ratelimit-unified-status", "rejected",
                "anthropic-ratelimit-unified-5h-reset", Long.toString(five.getEpochSecond())), 429, clock).poll();
        assertThat(accounts.list(OrchestratorAccounts.Kind.CLAUDE).get(0).limitedUntil()).isEqualTo(five);

        usage(Map.of("anthropic-ratelimit-unified-5h-utilization", "1.0",
                "anthropic-ratelimit-unified-5h-reset", Long.toString(five.getEpochSecond()),
                "anthropic-ratelimit-unified-7d-utilization", "1.0",
                "anthropic-ratelimit-unified-7d-reset", Long.toString(seven.getEpochSecond())), 429, clock).poll();

        assertThat(accounts.list(OrchestratorAccounts.Kind.CLAUDE).get(0).limitedUntil()).isEqualTo(seven);
    }

    @Test
    void anAccountWithoutAFiveHourWindowIsNotHeldOut() {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "a", "tok");
        usage(Map.of("anthropic-ratelimit-unified-status", "rejected",
                "anthropic-ratelimit-unified-7d-utilization", "0.5"), 429, clock).poll();

        PoolCredentials.Entry entry = accounts.book(OrchestratorAccounts.Kind.CLAUDE).accounts().get(0);
        assertThat(entry.limitedUntil()).isNull();
        assertThat(entry.assignableAt(NOW)).isTrue();
    }

    private Instant heldUntil() {
        return accounts.book(OrchestratorAccounts.Kind.CLAUDE).accounts().get(0).limitedUntil();
    }

    private static Map<String, String> read(String status, String five, String seven) {
        return Map.of("anthropic-ratelimit-unified-status", status, "anthropic-ratelimit-unified-5h-utilization", five,
                "anthropic-ratelimit-unified-7d-utilization", seven);
    }

    @ParameterizedTest
    @ValueSource(strings = {"allowed", "allowed_warning"})
    void aHoldIsTakenOffByAReadingThatSaysTheAccountIsAllowed(String status) {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "a", "tok");
        accounts.book(OrchestratorAccounts.Kind.CLAUDE).hold("a", NOW.plus(Duration.ofDays(1)));

        usage(read(status, "0.1", "0.6"), 200, clock).poll();

        assertThat(heldUntil()).isNull();
    }

    @Test
    void aHoldStaysWhileTheReadingIsRejectedFullWithoutAStatusOrFailed() {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "a", "tok");
        Instant held = NOW.plus(Duration.ofDays(1));
        accounts.book(OrchestratorAccounts.Kind.CLAUDE).hold("a", held);

        usage(read("rejected", "0.1", "0.6"), 429, clock).poll();
        assertThat(heldUntil()).as("rejected").isEqualTo(held);
        usage(read("allowed", "0.1", "1.0"), 200, clock).poll();
        assertThat(heldUntil()).as("the 7-day window is full").isEqualTo(held);
        usage(read("allowed", "1.0", "0.6"), 200, clock).poll();
        assertThat(heldUntil()).as("the 5-hour window is full").isEqualTo(held);
        usage(Map.of("anthropic-ratelimit-unified-7d-utilization", "0.6"), 200, clock).poll();
        assertThat(heldUntil()).as("no status").isEqualTo(held);
        usage(Map.of(), 500, clock).poll();
        assertThat(heldUntil()).as("a failed reading").isEqualTo(held);
    }

    @Test
    void aHoldSetWhileTheAccountWasBeingReadIsNotTakenOffByThatReading() {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "a", "tok");
        PoolCredentials.Book book = accounts.book(OrchestratorAccounts.Kind.CLAUDE);
        book.hold("a", NOW.plusSeconds(600));
        Instant refused = NOW.plus(Duration.ofDays(2));
        new ClaudeUsage(accounts, request -> {
            book.hold("a", refused);
            return new Reply(request, 200, read("allowed", "0.1", "0.6"), "");
        }, Duration.ofSeconds(5), clock, true).poll();

        assertThat(heldUntil()).isEqualTo(refused);
    }

    @Test
    void aFullFiveHourWindowDoesNotShortenAHoldThatEndsLater() {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "a", "tok");
        Instant weekly = NOW.plus(Duration.ofDays(2));
        accounts.book(OrchestratorAccounts.Kind.CLAUDE).hold("a", weekly);

        usage(Map.of("anthropic-ratelimit-unified-status", "rejected", "anthropic-ratelimit-unified-5h-utilization", "1.0",
                "anthropic-ratelimit-unified-5h-reset", Long.toString(NOW.plusSeconds(3600).getEpochSecond())), 429, clock).poll();

        assertThat(heldUntil()).isEqualTo(weekly);
    }

    @Test
    void anAccountWithNoSignInIsNotProbed() {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "out", null);
        int[] calls = {0};
        ClaudeUsage usage = new ClaudeUsage(accounts, request -> {
            calls[0]++;
            return new Reply(request, 200, Map.of(), "");
        }, Duration.ofSeconds(5), clock, true);

        usage.poll();

        assertThat(calls[0]).isZero();
    }

    @Test
    void theLoginFileSuppliesTheAccessTokenOnlyWhileItHasNotExpired() throws IOException {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "f", null);
        Path file = accounts.book(OrchestratorAccounts.Kind.CLAUDE).accounts().get(0).dir().resolve(".credentials.json");
        ClaudeUsage usage = usage(Map.of(), 200, clock);

        Files.writeString(file, "{\"claudeAiOauth\":{\"accessToken\":\"t\",\"expiresAt\":" + (NOW.toEpochMilli() + 60_000) + "}}");
        assertThat(usage.accessToken(file.getParent())).contains("t");
        Files.writeString(file, "{\"claudeAiOauth\":{\"accessToken\":\"t\",\"expiresAt\":" + (NOW.toEpochMilli() - 1) + "}}");
        assertThat(usage.accessToken(file.getParent())).isEmpty();
        Files.writeString(file, "not json");
        assertThat(usage.accessToken(file.getParent())).isEmpty();
    }

    private record Reply(HttpRequest request, int status, Map<String, String> headerMap, String body)
            implements HttpResponse<String> {
        @Override
        public int statusCode() {
            return status;
        }

        @Override
        public Optional<HttpResponse<String>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public HttpHeaders headers() {
            return HttpHeaders.of(headerMap.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey,
                    e -> List.of(e.getValue()))), (a, b) -> true);
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public URI uri() {
            return request.uri();
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }

    @Test
    void anAccountAt98PercentSendsItsIdleConversationsAndTheirRecordsToTheAccountBelowTheLine() throws IOException {
        String rec = "rec-" + UUID.randomUUID();
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "full", "tok-full");
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "room", "tok-room");
        Path record = accounts.book(OrchestratorAccounts.Kind.CLAUDE).accounts().get(0).dir().resolve("projects/-w/"+rec+".jsonl");
        Files.createDirectories(record.getParent());
        Files.writeString(record, "{}");
        String session = "s-move-" + rec;
        store.open(session, rec, "claude", "person:user1");
        store.credentialAccount(session, "full");
        ClaudeUsage usage = usageByToken(Map.of("tok-full", "0.98", "tok-room", "0.2"), clock);

        usage.poll();

        assertThat(store.credentialAccount(session)).contains("room");
        assertThat(accounts.book(OrchestratorAccounts.Kind.CLAUDE).accounts().get(1).dir().resolve("projects/-w/"+rec+".jsonl"))
                .hasContent("{}");
    }

    @Test
    void readingDoesNotWaitForTheMovesAndOneMoveRunsAtATime() {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "full", "tok-full");
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "room", "tok-room");
        String session = "s-later-" + UUID.randomUUID();
        store.open(session, "rec-" + UUID.randomUUID(), "claude", "person:user1");
        store.credentialAccount(session, "full");
        List<Runnable> handed = new ArrayList<>();
        ClaudeUsage usage = usageByToken(Map.of("tok-full", "0.98", "tok-room", "0.2"), clock, handed::add);

        usage.poll();
        usage.poll();
        assertThat(handed).hasSize(1);
        assertThat(store.credentialAccount(session)).contains("full");

        handed.get(0).run();
        assertThat(store.credentialAccount(session)).contains("room");
        usage.poll();
        assertThat(handed).as("the next reading looks again").hasSize(2);
    }

    @Test
    void nothingMovesWhenNoAccountIsBelowTheLineAndAnAccountBelowItKeepsItsConversations() {
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "a", "tok-a");
        accounts.add(OrchestratorAccounts.Kind.CLAUDE, "root", "b", "tok-b");
        String stay = "s-stay-" + UUID.randomUUID();
        store.open(stay, "rec-" + UUID.randomUUID(), "claude", "person:user1");
        store.credentialAccount(stay, "a");

        usageByToken(Map.of("tok-a", "0.99", "tok-b", "0.99"), clock).poll();
        assertThat(store.credentialAccount(stay)).as("no target below 98%").contains("a");

        usageByToken(Map.of("tok-a", "0.5", "tok-b", "0.99"), clock).poll();
        assertThat(store.credentialAccount(stay)).as("a is below the line").contains("a");
    }
}
