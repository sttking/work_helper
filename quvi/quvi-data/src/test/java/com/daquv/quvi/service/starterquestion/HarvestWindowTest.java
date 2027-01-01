package com.daquv.quvi.service.starterquestion;

import com.daquv.quvi.service.starterquestion.UtteranceDrawStore.Window;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 스케줄 수확은 운영자가 정한 요일·시간대 안에서만 시작한다. 자정을 넘기는 시간대는 시작한 날의 요일을 따르고,
 * 24:00 은 하루의 끝이며, 시간대가 하나도 없으면 어느 때도 아니다(수확 시간을 안 정한 Universe 는 스케줄로 수확하지 않는다).
 *
 * Rule: SQ-I38
 */
class HarvestWindowTest {

    // 2026-11-09 월, 10 화, 11 수, 13 금, 14 토
    private static final List<Window> WINDOWS = List.of(
            new Window(Set.of(1, 2), "00:00", "24:00"),
            new Window(Set.of(3, 4, 5, 6, 7), "19:00", "07:00"));

    @Test
    void mondayAndTuesdayAreOpenAllDay() {
        assertThat(HarvestWindow.contains(WINDOWS, at(9, 0, 0))).isTrue();
        assertThat(HarvestWindow.contains(WINDOWS, at(9, 12, 30))).isTrue();
        assertThat(HarvestWindow.contains(WINDOWS, at(10, 23, 59))).isTrue();
    }

    @Test
    void otherDaysOpenAfterWorkAndRunPastMidnightUnderTheDayTheyStartedOn() {
        assertThat(HarvestWindow.contains(WINDOWS, at(11, 12, 0))).isFalse();
        assertThat(HarvestWindow.contains(WINDOWS, at(11, 18, 59))).isFalse();
        assertThat(HarvestWindow.contains(WINDOWS, at(11, 19, 0))).isTrue();
        // 수요일 19:00 에 시작한 시간대는 목요일 06:59 까지다.
        assertThat(HarvestWindow.contains(WINDOWS, at(12, 6, 59))).isTrue();
        assertThat(HarvestWindow.contains(WINDOWS, at(12, 7, 0))).isFalse();
        // 일요일 밤에 시작한 시간대는 월요일 07:00 이 아니라 월요일 종일 열린 시간대가 이어받는다.
        assertThat(HarvestWindow.contains(WINDOWS, at(15, 23, 0))).isTrue();
    }

    @Test
    void noWindowIsNeverOpenAndAnUnreadableOneIsSkipped() {
        assertThat(HarvestWindow.contains(List.of(), at(9, 12, 0))).isFalse();
        assertThat(HarvestWindow.contains(List.of(new Window(Set.of(1), "99:99", "07:00")), at(9, 12, 0))).isFalse();
        assertThat(HarvestWindow.contains(List.of(new Window(Set.of(1), "07:00", "07:00")), at(9, 7, 0))).isFalse();
    }

    private static LocalDateTime at(int day, int hour, int minute) {
        return LocalDateTime.of(2026, 11, day, hour, minute);
    }
}
