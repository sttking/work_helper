package com.daquv.quvi.service.sl.codemapping;

import com.daquv.quvi.exception.BusinessException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 자동 수집의 다음 회차는 마지막 수집(사람이 누른 것 포함) 뒤의 첫 예약 시점이고, 한 번도
 * 수집하지 않은 매핑은 기다리지 않고 지금 돈다. manual 은 돌지 않는다. 스케줄러가 읽지 못할 시점은 저장되지 않는다
 * — 저장되면 그 매핑은 켜진 것으로 보이는데 영영 돌지 않는다.
 *
 * Rule: CM-I14
 */
class CollectionScheduleTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 10, 16, 14, 0);

    @Test
    @DisplayName("manual·빈 값은 돌지 않는다")
    void manualNeverRuns() {
        assertThat(CollectionSchedule.nextAfter("manual", null, NOW)).isNull();
        assertThat(CollectionSchedule.nextAfter(null, null, NOW)).isNull();
        assertThat(CollectionSchedule.nextAfter(" ", NOW.minusDays(3), NOW)).isNull();
    }

    @Test
    @DisplayName("한 번도 수집하지 않은 매핑은 지금 돈다")
    void neverCollectedRunsNow() {
        assertThat(CollectionSchedule.nextAfter("0 0 3 * * *", null, NOW)).isEqualTo(NOW);
    }

    @Test
    @DisplayName("다음 회차는 마지막 수집 뒤의 첫 예약 시점 — 놓친 회차는 한 번으로 접힌다")
    void nextIsFirstFireAfterLastCollection() {
        LocalDateTime collectedYesterday = LocalDateTime.of(2026, 10, 15, 3, 0, 5);
        assertThat(CollectionSchedule.nextAfter("0 0 3 * * *", collectedYesterday, NOW))
                .isEqualTo(LocalDateTime.of(2026, 10, 16, 3, 0));
        LocalDateTime collectedLastWeek = LocalDateTime.of(2026, 10, 1, 3, 0, 5);
        assertThat(CollectionSchedule.nextAfter("0 0 3 * * *", collectedLastWeek, NOW))
                .isEqualTo(LocalDateTime.of(2026, 10, 2, 3, 0));
        // 사람이 02:59 에 눌렀어도 03:00 회차는 돈다 — 마지막 수집 뒤의 첫 시점이 03:00 이다.
        assertThat(CollectionSchedule.nextAfter("0 0 3 * * *", LocalDateTime.of(2026, 10, 16, 2, 59), NOW))
                .isEqualTo(LocalDateTime.of(2026, 10, 16, 3, 0));
    }

    @Test
    @DisplayName("저장 전에 보이는 다음 시각은 cron 이 실제로 맞는 날이다 — 31일이 없는 달은 건너뛴다")
    void upcomingSkipsMonthsWithoutTheDay() {
        assertThat(CollectionSchedule.upcoming("0 0 3 31 * *", NOW, 3)).containsExactly(
                LocalDateTime.of(2026, 10, 31, 3, 0),
                LocalDateTime.of(2026, 12, 31, 3, 0),
                LocalDateTime.of(2027, 1, 31, 3, 0));
        assertThat(CollectionSchedule.upcoming("0 0 3 29 2 *", NOW, 1))
                .containsExactly(LocalDateTime.of(2028, 2, 29, 3, 0));
    }

    @Test
    @DisplayName("한 번도 수집하지 않은 매핑의 다음 세 번은 지금부터다 — 머리 줄의 다음 자동 수집과 같은 첫 회차")
    void runsOfNeverCollectedStartNow() {
        LocalDateTime first = CollectionSchedule.nextAfter("0 0 3 31 * *", null, NOW);
        assertThat(CollectionSchedule.runsFrom("0 0 3 31 * *", first, NOW, 3)).containsExactly(
                NOW,
                LocalDateTime.of(2026, 10, 31, 3, 0),
                LocalDateTime.of(2026, 12, 31, 3, 0));
    }

    @Test
    @DisplayName("다음 세 번은 마지막 수집 뒤의 첫 회차부터 — 놓친 회차는 지금 한 번으로 접힌다")
    void runsFollowTheLastCollection() {
        LocalDateTime collected = LocalDateTime.of(2026, 10, 15, 3, 0, 5);
        LocalDateTime first = CollectionSchedule.nextAfter("0 0 3 * * *", collected, NOW);
        assertThat(CollectionSchedule.runsFrom("0 0 3 * * *", first, NOW, 3)).containsExactly(
                NOW,
                LocalDateTime.of(2026, 10, 17, 3, 0),
                LocalDateTime.of(2026, 10, 18, 3, 0));
        LocalDateTime later = LocalDateTime.of(2026, 10, 31, 3, 0);
        assertThat(CollectionSchedule.runsFrom("0 0 3 31 * *", later, NOW, 3)).containsExactly(
                later,
                LocalDateTime.of(2026, 12, 31, 3, 0),
                LocalDateTime.of(2027, 1, 31, 3, 0));
        assertThat(CollectionSchedule.runsFrom("manual", NOW, NOW, 3)).isEmpty();
    }

    @Test
    @DisplayName("돌지 않는 시점은 다음 시각이 없다 — 저장이 거부하는 값은 valid 도 아니다")
    void upcomingIsEmptyWhenNothingRuns() {
        assertThat(CollectionSchedule.upcoming("manual", NOW, 3)).isEmpty();
        assertThat(CollectionSchedule.upcoming("every day", NOW, 3)).isEmpty();
        assertThat(CollectionSchedule.isValid("0 0/30 9-18 * * MON-FRI")).isFalse();
        assertThat(CollectionSchedule.isValid("manual")).isFalse();
        assertThat(CollectionSchedule.isValid("0 0 3 31 * *")).isTrue();
    }

    @Test
    @DisplayName("읽을 수 없거나 column 폭을 넘는 cron 은 저장이 거부된다")
    void unreadableScheduleIsRejected() {
        assertThatThrownBy(() -> CollectionSchedule.requireValid("every day"))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> CollectionSchedule.requireValid("0 0/30 9-18 * * MON-FRI"))
                .isInstanceOf(BusinessException.class);
        assertThatCode(() -> CollectionSchedule.requireValid("0 0 3 * * MON")).doesNotThrowAnyException();
        assertThatCode(() -> CollectionSchedule.requireValid("manual")).doesNotThrowAnyException();
        assertThatCode(() -> CollectionSchedule.requireValid(null)).doesNotThrowAnyException();
    }
}
