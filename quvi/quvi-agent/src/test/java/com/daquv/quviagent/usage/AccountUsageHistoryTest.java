package com.daquv.quviagent.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * invariant — the usage history keeps one row per account, window and five minutes: the highest value read in it, never the
 * peak of the cycle before a reset under the new cycle, and no row where nothing was read; a retention period deletes what is
 * older and none deletes nothing. A history that cannot be written throws nothing at the reading.
 *
 * Rule: AGH-I43
 */
@SpringBootTest
class AccountUsageHistoryTest {

    private static final Instant T = Instant.parse("2026-12-19T00:01:00Z");
    private static final Instant RESET = Instant.parse("2026-12-20T00:00:00Z");

    @Autowired
    private AccountUsageHistory history;
    @Autowired
    private QuringAccountUsageRepository rows;
    @Autowired
    private PlatformTransactionManager transactions;
    @Autowired
    private JdbcTemplate jdbc;

    @BeforeEach
    void fresh() {
        jdbc.update("DELETE FROM quring_account_usage");
    }

    private void read(String account, Integer percent, Instant reset, Instant at) {
        history.record("claude", account, AccountUsageHistory.SEVEN_DAY, percent, reset, at);
    }

    private List<Integer> percents() {
        return jdbc.queryForList("SELECT used_percent FROM quring_account_usage ORDER BY account_nm, bucket_start",
                Integer.class);
    }

    @Test
    void fiveMinutesKeepTheHighestValueAndAnUnreadOneHasNoRow() {
        read("a", 40, RESET, T);
        read("a", 42, RESET.plusSeconds(2), T.plusSeconds(60));
        read("a", 41, RESET, T.plusSeconds(120));
        read("a", null, null, T.plusSeconds(600));
        read("a", 45, RESET, T.plusSeconds(900));
        read("b", 7, null, T);

        assertThat(percents()).containsExactly(42, 45, 7);
    }

    @Test
    void aResetInsideFiveMinutesStartsOverAndAReadingOfTheEndedCycleDoesNotReturn() {
        read("a", 100, RESET, T);
        read("a", 0, RESET.plus(Duration.ofDays(7)), T.plusSeconds(60));
        read("a", 100, RESET, T.plusSeconds(61));

        assertThat(percents()).containsExactly(0);
    }

    @Test
    void readingsOfSeveralInstancesAtOnceMakeOneRow() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch go = new CountDownLatch(1);
        for (int i = 1; i <= 8; i++) {
            int percent = i * 10;
            pool.submit(() -> {
                go.await();
                read("a", percent, RESET, T);
                return null;
            });
        }
        go.countDown();
        pool.shutdown();

        assertThat(pool.awaitTermination(20, TimeUnit.SECONDS)).isTrue();
        assertThat(percents()).containsExactly(80);
    }

    @Test
    void anAccountNameAsLongAsTheAccountTableHoldsIsKept() {
        read("a".repeat(100), 10, RESET, T);

        assertThat(percents()).containsExactly(10);
    }

    @Test
    void aHistoryThatGetsNoConnectionDoesNotStopTheReading() {
        AccountUsageHistory down = new AccountUsageHistory(rows, new NoConnection());

        assertThatCode(() -> down.record("claude", "a", AccountUsageHistory.SEVEN_DAY, 10, RESET, T))
                .doesNotThrowAnyException();
        assertThat(percents()).isEmpty();
    }

    @Test
    void aRetentionPeriodDeletesWhatIsOlderAndZeroKeepsEverything() {
        for (int day : List.of(0, 5, 9, 10)) {
            read("a", day, RESET, T.plus(Duration.ofDays(day)));
        }

        assertThat(sweeper(0).sweep()).isZero();
        assertThat(sweeper(3).sweep()).isEqualTo(2);
        assertThat(percents()).containsExactly(9, 10);
    }

    private UsageRetention sweeper(int days) {
        return new UsageRetention(List.of(new UsageRetention.Rows(rows::firstBucket, rows::deleteBefore)), () -> days, transactions, Clock.fixed(T.plus(Duration.ofDays(10)), ZoneOffset.UTC),
                Duration.ofHours(1), Duration.ZERO);
    }
}
