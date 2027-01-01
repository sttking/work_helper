package com.daquv.quvi.service.sl.drift;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — Drift Watch 의 주기는 Universe 마다 마지막 바퀴로부터 잰다. tick 마다 돌면 instance 수만큼 자주 읽어
 * "두 번 연속" 이 그만큼 빨리 찬다. 스위치가 켜진 뒤 아직 읽지 않은 Universe 는 주기가 덜 찼어도 읽는다 — 켠 직후의 첫 읽기가
 * lease 를 못 잡았을 때 다음 tick 이 받는다.
 *
 * Rule: SL-I67
 */
class DriftWatchRunnerDueTest {

    private static final long DAY = 86_400_000L;
    private static final long HOUR = 3_600_000L;
    private static final LocalDateTime LAST = LocalDateTime.of(2026, 11, 5, 3, 0);

    private final DriftWatchRunner runner = new DriftWatchRunner(null, null, null, null, null, 3600, DAY, HOUR);

    @Test
    void neverRun_isDue() {
        assertThat(runner.due(null, null, LAST)).isTrue();
    }

    @Test
    void anHourAfterTheLastRun_isNotDue() {
        assertThat(runner.due(LAST, null, LAST.plusHours(1))).isFalse();
    }

    @Test
    void aTickSlightlyEarlyForThePeriod_isStillDue() {
        assertThat(runner.due(LAST, null, LAST.plusHours(23).plusMinutes(40))).isTrue();
    }

    @Test
    void turnedOnAfterTheLastRun_isDueBeforeThePeriod() {
        assertThat(runner.due(LAST, LAST.plusHours(2), LAST.plusHours(3))).isTrue();
    }

    @Test
    void turnedOnBeforeTheLastRun_waitsForThePeriod() {
        assertThat(runner.due(LAST, LAST.minusHours(1), LAST.plusHours(3))).isFalse();
    }
}
