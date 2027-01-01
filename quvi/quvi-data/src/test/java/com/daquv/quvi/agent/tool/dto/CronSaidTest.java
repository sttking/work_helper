package com.daquv.quvi.agent.tool.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;
import java.util.TreeSet;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.scheduling.support.CronExpression;

import com.daquv.quvi.i18n.UiLanguage;

/**
 * Purpose: boundary — the words a card puts in place of a schedule name the days the scheduler really runs it on, and an
 * expression that has no single plain reading is left as it is written.
 *
 * Rule: UX-I28
 */
class CronSaidTest {

    private static final List<String> DAYS = List.of("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun");

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "0 17 2 * * WED,FRI | 매주 수·금 02:17 | every Wed, Fri 02:17",
            "0 0 3 * * *        | 매일 03:00 | every day 03:00",
            "0 30 9 * * MON-FRI | 평일(월–금) 09:30 | weekdays (Mon–Fri) 09:30",
            "0 0 0 1 * *        | 매월 1일 00:00 | day 1 of every month 00:00"})
    void aScheduleIsReadInThePersonsLanguage(String expression, String korean, String english) {
        CardValue said = CardValue.cron(expression);

        assertThat(said.in(UiLanguage.KO)).isEqualTo(korean);
        assertThat(said.in(UiLanguage.EN)).isEqualTo(english);
        assertThat(said.raw()).isEqualTo(expression);
        assertThat(said.coded()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"0-7", "SUN-7", "7-2", "SAT-SUN", "SUN", "7", "0", "5-7", "MON-SAT", "SUN,SAT"})
    void theDaysNamedAreTheDaysItRunsOn(String dayOfWeek) {
        String expression = "0 0 5 * * " + dayOfWeek;
        CronExpression cron = CronExpression.parse(expression);
        TreeSet<String> runs = new TreeSet<>();
        LocalDateTime at = LocalDateTime.of(2026, 1, 1, 0, 0);
        for (int i = 0; i < 14; i++) {
            at = cron.next(at);
            runs.add(DAYS.get(at.getDayOfWeek().getValue() - 1));
        }

        String said = CardValue.cron(expression).in(UiLanguage.EN);

        assertThat(DAYS.stream().filter(day -> said.contains(day) || said.contains("every day")))
                .as(said).containsExactlyInAnyOrderElementsOf(runs);
    }

    @ParameterizedTest
    @ValueSource(strings = {"0 0 3 1 * MON", "5 0 3 * * *", "0 0 3 * 1-6 *", "0 0 3 ? * 2#1", "0 */7 * * * *", "0 0 5 * * FRI-MON"})
    void anExpressionWithNoPlainReadingStaysAsItIsWritten(String expression) {
        assertThat(CardValue.cron(expression).in(UiLanguage.KO)).isEqualTo(expression);
        assertThat(CardValue.cron(expression).coded()).isFalse();
    }
}
