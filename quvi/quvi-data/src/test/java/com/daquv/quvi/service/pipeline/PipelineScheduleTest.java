package com.daquv.quvi.service.pipeline;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * invariant — 일정 시점은 저장·켬 뒤의 것만 돌고, 밀린 시점이 여럿이어도 가장 늦은 하나로 한 번 돈다. cron 은 KST 로 읽는다.
 * Rule: DP-I5
 */
class PipelineScheduleTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final String NIGHTLY = "0 0 2 * * *";

    @Test
    void aPointBeforeTheSaveDoesNotRun() {
        LocalDateTime saved = LocalDateTime.of(2026, 12, 12, 2, 30);
        assertThat(PipelineScheduler.duePoint(NIGHTLY, saved, LocalDateTime.of(2026, 12, 12, 23, 0), KST)).isNull();
    }

    @Test
    void severalMissedPointsRunOnceAtTheLatest() {
        LocalDateTime since = LocalDateTime.of(2026, 12, 9, 3, 0);
        assertThat(PipelineScheduler.duePoint(NIGHTLY, since, LocalDateTime.of(2026, 12, 12, 9, 0), KST))
                .isEqualTo(LocalDateTime.of(2026, 12, 12, 2, 0));
    }

    @Test
    void cronIsReadInKstWhateverTheServerClock() {
        // 02:00 KST = 전날 17:00 UTC
        LocalDateTime since = LocalDateTime.of(2026, 12, 11, 16, 0);
        assertThat(PipelineScheduler.duePoint(NIGHTLY, since, LocalDateTime.of(2026, 12, 11, 16, 59), UTC)).isNull();
        assertThat(PipelineScheduler.duePoint(NIGHTLY, since, LocalDateTime.of(2026, 12, 11, 17, 1), UTC))
                .isEqualTo(LocalDateTime.of(2026, 12, 11, 17, 0));
    }
}
