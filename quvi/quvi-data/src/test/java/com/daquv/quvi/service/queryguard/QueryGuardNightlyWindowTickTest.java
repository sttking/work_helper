package com.daquv.quvi.service.queryguard;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Purpose: refactor-safety — 매분 tick 이 야간 창 [start, end) 안인지와, 하루 한 번 guard 에 넘길 날짜를 정하는 판단.
 * 시작 분은 들고 끝 분은 빠지며, 날짜는 JVM 기본 zone 이 아니라 KST 날짜다.
 */
class QueryGuardNightlyWindowTickTest {

    private static final QueryGuardSettingsResolver.NightlyWindow WINDOW =
            new QueryGuardSettingsResolver.NightlyWindow(LocalTime.of(2, 0), LocalTime.of(6, 0));

    @Test
    @DisplayName("시작 분은 창 안이고, 날짜는 UTC 가 아니라 KST 날짜다")
    void startMinuteIsInsideWithKstDate() {
        // 2026-11-17T17:00Z = 2026-11-18 02:00 KST
        assertThat(QueryGuardScheduleDispatcher.cycleDayInWindow(WINDOW, Instant.parse("2026-11-17T17:00:00Z")))
                .contains(LocalDate.of(2026, 11, 18));
    }

    @Test
    @DisplayName("끝 분 직전까지는 창 안이다")
    void lastMinuteBeforeEndIsInside() {
        assertThat(QueryGuardScheduleDispatcher.cycleDayInWindow(WINDOW, Instant.parse("2026-11-17T20:59:00Z")))
                .contains(LocalDate.of(2026, 11, 18));
    }

    @Test
    @DisplayName("끝 분은 창 밖이다")
    void endMinuteIsOutside() {
        assertThat(QueryGuardScheduleDispatcher.cycleDayInWindow(WINDOW, Instant.parse("2026-11-17T21:00:00Z")))
                .isEmpty();
    }

    @Test
    @DisplayName("시작 직전은 창 밖이다")
    void beforeStartIsOutside() {
        assertThat(QueryGuardScheduleDispatcher.cycleDayInWindow(WINDOW, Instant.parse("2026-11-17T16:59:00Z")))
                .isEmpty();
    }

    @Test
    @DisplayName("UTC 로는 02:00~06:00 이어도 KST 로 창 밖이면 밖이다")
    void utcWindowTimeIsNotKstWindowTime() {
        // 2026-11-18T03:00Z = 2026-11-18 12:00 KST
        assertThat(QueryGuardScheduleDispatcher.cycleDayInWindow(WINDOW, Instant.parse("2026-11-18T03:00:00Z")))
                .isEmpty();
    }
}
