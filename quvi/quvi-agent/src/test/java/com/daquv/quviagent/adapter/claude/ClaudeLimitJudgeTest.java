package com.daquv.quviagent.adapter.claude;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.daquv.quviagent.adapter.event.LimitKind;

/**
 * invariant — an orchestrator outage is judged in one place, from what Claude said and never from the exit alone, and Claude
 * explaining an outage is not one.
 * Rule: AGH-I16, AGH-C11
 */
class ClaudeLimitJudgeTest {

    private static final Instant NOW = Instant.parse("2026-12-15T00:00:00Z");

    private static ClaudeLimitJudge.Judgement judge(String text) {
        return ClaudeLimitJudge.judge(text, null, NOW).orElse(null);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "You've hit your session limit · resets 3pm (Asia/Seoul)|QUOTA|false",
            "You've hit your weekly limit · resets Dec 20, 10pm (Asia/Seoul)|QUOTA|false",
            "Claude usage limit reached|QUOTA|false",
            "API Error: 529 {\"type\":\"error\",\"error\":{\"type\":\"overloaded_error\"}}|UNAVAILABLE|true",
            "API Error: 503 service unavailable|UNAVAILABLE|true",
            "API Error: 429 rate limited|RATE|true",
            "{\"type\":\"error\",\"error\":{\"type\":\"rate_limit_error\"}}|RATE|true",
            "API Error: 401 Invalid authentication credentials|AUTH|false",
            "Not logged in · Please run /login|AUTH|false",
            "OAuth token has expired|AUTH|false",
    })
    void anOutageIsSortedByKindAndByWhetherAnotherTryCouldWork(String said, LimitKind kind, boolean retryable) {
        ClaudeLimitJudge.Judgement j = judge(said);
        assertThat(j).isNotNull();
        assertThat(j.kind()).isEqualTo(kind);
        assertThat(j.retryable()).isEqualTo(retryable);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "You've hit your weekly limit · resets Dec 20, 10pm (Asia/Seoul)|2026-12-20T13:00:00Z",
            "You've hit your session limit · resets 1pm (Asia/Seoul)|2026-12-15T04:00:00Z",
            "You've hit your weekly limit · resets 8am (Asia/Seoul)|2026-12-15T23:00:00Z",
            "You've hit your 5-hour limit · resets in 2 hours|2026-12-15T02:00:00Z",
            "You've hit your weekly limit · resets Jan 2, 9:30am (UTC)|2027-01-02T09:30:00Z",
    })
    void theResetTimeIsReadWhenClaudeSaysItAndTheZoneIsKnown(String said, Instant resetAt) {
        assertThat(judge(said).resetAt()).isEqualTo(resetAt);
    }

    // 2026-12-19: 12:50 에 풀린 한도의 거절이 12:50:00 에 처리되어 다음 날 12:50 으로 읽혔고, 계정이 하루 빠졌다.
    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "none", value = {
            "session|12:50pm (Asia/Seoul)|2026-12-19T03:49:54Z|2026-12-19T03:50:00Z",
            "session|12:50pm (Asia/Seoul)|2026-12-19T03:50:00Z|none",
            "5-hour|12:50pm (Asia/Seoul)|2026-12-19T05:00:00Z|none",
            "session|3am (Asia/Seoul)|2026-12-19T13:00:00Z|2026-12-19T18:00:00Z",
            "session|3pm (Asia/Seoul)|2026-12-19T00:00:00Z|2026-12-19T05:00:00Z",
            "session|Dec 22, 10pm (Asia/Seoul)|2026-12-19T03:50:00Z|2026-12-22T13:00:00Z",
            "weekly|12:50pm (Asia/Seoul)|2026-12-19T03:50:00Z|2026-12-20T03:50:00Z",
    })
    void aSessionLimitsTimeOfDayIsWithinFiveHoursAndOneJustPassedIsNotTomorrows(String window, String at, Instant now,
                                                                             Instant resetAt) {
        assertThat(ClaudeLimitJudge.judge("You've hit your " + window + " limit · resets " + at, null, now)).get()
                .satisfies(j -> {
                    assertThat(j.kind()).isEqualTo(LimitKind.QUOTA);
                    assertThat(j.resetAt()).isEqualTo(resetAt);
                });
    }

    @Test
    void aTimeWithNoZoneIsNotGuessed() {
        assertThat(judge("You've hit your session limit · resets 3pm").resetAt()).isNull();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "`api error: 529` is what the CLI prints on an overload",
            "The detector matches `You've hit your weekly limit` and `usage limit reached`",
            "**API Error: 529** means the provider is overloaded",
            "- api error: 429 is a rate limit",
            "# You've hit your weekly limit",
            "API 529 오류는 과부하를 뜻한다 — api error: 529",
            "Here are the tables you asked about",
    })
    void claudeExplainingAnOutageIsNotAnOutage(String prose) {
        assertThat(judge(prose)).isNull();
    }

    @Test
    void theStatusTheResultCarriesIsUsedOnlyWhenTheWordsSayNothing() {
        assertThat(ClaudeLimitJudge.judge("something went wrong", 529, NOW)).get().extracting(ClaudeLimitJudge.Judgement::kind)
                .isEqualTo(LimitKind.UNAVAILABLE);
        assertThat(ClaudeLimitJudge.judge("something went wrong", 429, NOW)).get().extracting(ClaudeLimitJudge.Judgement::kind)
                .isEqualTo(LimitKind.RATE);
        assertThat(ClaudeLimitJudge.judge("something went wrong", 401, NOW)).get().extracting(ClaudeLimitJudge.Judgement::kind)
                .isEqualTo(LimitKind.AUTH);
        assertThat(ClaudeLimitJudge.judge("something went wrong", 400, NOW)).isEmpty();
        assertThat(ClaudeLimitJudge.judge("api error: 529 overloaded", 429, NOW)).get()
                .extracting(ClaudeLimitJudge.Judgement::kind).isEqualTo(LimitKind.UNAVAILABLE);
    }

    @Test
    void aMultiLineBodyIsReadLineByLineAndTheFirstHitWins() {
        ClaudeLimitJudge.Judgement j = judge("Working on it\nAPI Error: 529 overloaded\nAPI Error: 429");
        assertThat(j.kind()).isEqualTo(LimitKind.UNAVAILABLE);
    }
}
