package com.daquv.quvi.service.auth;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 한 로그인 id 에 실패가 한도만큼 쌓이면 그 id 가 정해진 시간만 멈추고, 멈춘 동안의
 *          시도는 세지도 연장하지도 않으며, 시간이 지나면 스스로 풀린다.
 *
 * Rule: AR-I4b
 */
class LoginAttemptGuardTest {

    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-02T00:00:00Z");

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
            return now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }
    }

    private final MutableClock clock = new MutableClock();
    private final LoginAttemptGuard guard =
            new LoginAttemptGuard(3, Duration.ofMinutes(15), Duration.ofMinutes(5), clock);

    @Test
    void failuresBelowTheLimitDoNotPause() {
        guard.recordFailure("kim");
        guard.recordFailure("kim");

        assertThat(guard.isPaused("kim")).isFalse();
    }

    @Test
    void reachingTheLimitPausesTheIdAndRefusesWithTooManyRequests() {
        failTimes("kim", 3);

        assertThat(guard.isPaused("kim")).isTrue();
        assertThatThrownBy(() -> guard.requireNotPaused("kim"))
                .isInstanceOfSatisfying(BusinessException.class,
                        e -> assertThat(e.getHttpStatus().value()).isEqualTo(429));
    }

    @Test
    void thePauseIsPerIdAndIgnoresCaseAndSurroundingSpace() {
        failTimes("Kim", 3);

        assertThat(guard.isPaused(" kim ")).isTrue();
        assertThat(guard.isPaused("lee")).isFalse();
    }

    @Test
    void thePauseEndsByItself() {
        failTimes("kim", 3);

        clock.advance(Duration.ofMinutes(5));

        assertThat(guard.isPaused("kim")).isFalse();
    }

    @Test
    void attemptsDuringThePauseDoNotExtendIt() {
        failTimes("kim", 3);
        clock.advance(Duration.ofMinutes(4));

        failTimes("kim", 10);
        clock.advance(Duration.ofMinutes(1));

        assertThat(guard.isPaused("kim")).isFalse();
    }

    @Test
    void failuresOutsideTheWindowDoNotAddUp() {
        failTimes("kim", 2);
        clock.advance(Duration.ofMinutes(16));
        guard.recordFailure("kim");

        assertThat(guard.isPaused("kim")).isFalse();
    }

    @Test
    void aSuccessClearsTheCount() {
        failTimes("kim", 2);
        guard.recordSuccess("kim");
        guard.recordFailure("kim");

        assertThat(guard.isPaused("kim")).isFalse();
    }

    @Test
    void aLimitOfZeroTurnsItOff() {
        LoginAttemptGuard off = new LoginAttemptGuard(0, Duration.ofMinutes(15), Duration.ofMinutes(5), clock);
        for (int i = 0; i < 50; i++) {
            off.recordFailure("kim");
        }

        assertThat(off.isPaused("kim")).isFalse();
    }

    @Test
    void anIdLongerThanTheColumnCountsAsItsTruncatedForm() {
        String longId = "a".repeat(5_000);
        failTimes(longId, 3);

        assertThat(guard.isPaused("a".repeat(100) + "b".repeat(50))).isTrue();
    }

    @Test
    void aLoggedIdCannotCarryLineBreaks() {
        assertThat(LoginAttemptGuard.loggable("kim\r\nFAKE line")).doesNotContain("\n", "\r");
        assertThat(LoginAttemptGuard.loggable("x".repeat(500))).hasSize(100);
    }

    @Test
    void aFullTableStillCountsAnIdItDoesNotTrackYet() {
        LoginAttemptGuard small = new LoginAttemptGuard(3, Duration.ofMinutes(15), Duration.ofMinutes(5), clock, 4);
        for (int i = 0; i < 4; i++) {
            small.recordFailure("fake" + i);
            clock.advance(Duration.ofSeconds(1));
        }
        for (int i = 0; i < 3; i++) {
            small.recordFailure("real");
        }

        assertThat(small.isPaused("real")).isTrue();
    }

    @Test
    void aFullTableKeepsPausedIdsPausedAndEvictsTheOldestFailureFirst() {
        LoginAttemptGuard small = new LoginAttemptGuard(3, Duration.ofMinutes(15), Duration.ofMinutes(5), clock, 3);
        for (int i = 0; i < 3; i++) {
            small.recordFailure("paused");
        }
        small.recordFailure("old");
        clock.advance(Duration.ofSeconds(1));
        small.recordFailure("newer");
        clock.advance(Duration.ofSeconds(1));
        small.recordFailure("newest");

        assertThat(small.isPaused("paused")).isTrue();
        small.recordFailure("old");
        small.recordFailure("old");
        assertThat(small.isPaused("old")).isFalse();
    }

    private void failTimes(String userId, int n) {
        for (int i = 0; i < n; i++) {
            guard.recordFailure(userId);
        }
    }
}
