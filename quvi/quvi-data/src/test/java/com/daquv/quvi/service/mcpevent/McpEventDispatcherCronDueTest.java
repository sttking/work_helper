package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.ZoneId;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — cron 조건의 확인 시각은 넘겨받은 시간대의 벽시계로 정해지고, 같은 입력이면 어느 host 에서나 답이 같다.
 */
class McpEventDispatcherCronDueTest {

    private static final ZoneId KST = ZoneId.of("Asia/Seoul");
    private static final ZoneId UTC = ZoneId.of("UTC");
    private static final McpEventCondition DAILY_0600 = cron("0 0 6 * * *");

    // 2026-11-10 05:00 KST
    private static final Instant LAST_CHECK = Instant.parse("2026-11-09T20:00:00Z");

    @Test
    void aDailyCronIsDueAtSixInTheGivenZone() {
        assertThat(McpEventDispatcher.isDue(DAILY_0600, LAST_CHECK, Instant.parse("2026-11-09T20:59:00Z"), KST)).isFalse();
        assertThat(McpEventDispatcher.isDue(DAILY_0600, LAST_CHECK, Instant.parse("2026-11-09T21:00:00Z"), KST)).isTrue();
    }

    @Test
    void inUtcTheSameCronFiresNineHoursLater() {
        Instant sixKst = Instant.parse("2026-11-09T21:00:00Z");

        assertThat(McpEventDispatcher.isDue(DAILY_0600, LAST_CHECK, sixKst, UTC)).isFalse();
        assertThat(McpEventDispatcher.isDue(DAILY_0600, LAST_CHECK, Instant.parse("2026-11-10T06:00:00Z"), UTC)).isTrue();
    }

    @Test
    void anUnparsableCronIsNeverDueAfterTheFirstCheck() {
        assertThat(McpEventDispatcher.isDue(cron("not a cron"), LAST_CHECK, Instant.parse("2026-12-01T00:00:00Z"), KST))
                .isFalse();
        assertThat(McpEventDispatcher.isDue(cron("not a cron"), null, LAST_CHECK, KST)).isTrue();
    }

    private static McpEventCondition cron(String expression) {
        McpEventCondition c = new McpEventCondition();
        c.setCron(expression);
        return c;
    }
}
