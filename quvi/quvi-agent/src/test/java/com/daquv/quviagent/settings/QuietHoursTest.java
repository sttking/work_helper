package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.settings.QuietHours.Window;

/**
 * invariant — the daily hours without ringing are read on the clock of the place they name: a night that crosses midnight is
 * one stretch, the end is not part of it, and outside it the next one is given.
 *
 * Rule: SBS-C9
 */
class QuietHoursTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final String NIGHT = "22:00-08:00";

    private static Window at(String value, String instant) {
        return QuietHours.window(value, SEOUL, Instant.parse(instant)).orElseThrow();
    }

    private static boolean quiet(String value, String instant) {
        return at(value, instant).covers(Instant.parse(instant));
    }

    @Test
    void aNightThatCrossesMidnightIsOneStretch() {
        assertThat(quiet(NIGHT, "2026-12-25T21:59:59+09:00")).isFalse();
        assertThat(quiet(NIGHT, "2026-12-25T22:00:00+09:00")).isTrue();
        assertThat(quiet(NIGHT, "2026-12-26T00:30:00+09:00")).isTrue();
        assertThat(quiet(NIGHT, "2026-12-26T07:59:59+09:00")).isTrue();
        assertThat(quiet(NIGHT, "2026-12-26T08:00:00+09:00")).as("the end is not in it").isFalse();
        assertThat(at(NIGHT, "2026-12-26T00:30:00+09:00").to()).isEqualTo(Instant.parse("2026-12-26T08:00:00+09:00"));
        assertThat(at(NIGHT, "2026-12-26T12:00:00+09:00").from()).as("the next one")
                .isEqualTo(Instant.parse("2026-12-26T22:00:00+09:00"));
    }

    @Test
    void hoursWithinOneDayEndThatDay() {
        assertThat(quiet("12:00-13:00", "2026-12-25T12:30:00+09:00")).isTrue();
        assertThat(quiet("12:00-13:00", "2026-12-25T13:30:00+09:00")).isFalse();
        assertThat(at("12:00-13:00", "2026-12-25T13:30:00+09:00").from())
                .isEqualTo(Instant.parse("2026-12-26T12:00:00+09:00"));
    }

    @Test
    void theZoneInTheValueWinsOverThePersonsOwn() {
        String instant = "2026-12-25T23:00:00+09:00";
        assertThat(quiet(NIGHT, instant)).isTrue();
        assertThat(quiet(NIGHT + " Europe/London", instant)).as("14:00 there").isFalse();
        assertThat(quiet(NIGHT + " Europe/London", "2026-12-26T09:00:00+09:00")).as("midnight there").isTrue();
    }

    @Test
    void theHoursFollowTheClockWhenItChanges() {
        Window spring = at(NIGHT + " Europe/Berlin", "2026-03-29T00:00:00+01:00");
        assertThat(spring.to()).isEqualTo(Instant.parse("2026-03-29T08:00:00+02:00"));
        assertThat(at("02:00-03:00 Europe/Berlin", "2026-03-29T00:00:00+01:00").from()).as("no such hour that night")
                .isEqualTo(Instant.parse("2026-03-30T02:00:00+02:00"));
    }

    @Test
    void whatIsNotTwoDifferentTimesAndARegionIsRefused() {
        for (String good : new String[] {NIGHT, "00:00-23:59", NIGHT + " Asia/Seoul"}) {
            assertThat(QuietHours.valid(good)).as(good).isTrue();
        }
        for (String bad : new String[] {"", "night", "22:00", "22:00-22:00", "24:00-08:00", "9:00-10:00", "22:00-08:60",
                NIGHT + " KST", NIGHT + " +09:00", NIGHT + " "}) {
            assertThat(QuietHours.valid(bad)).as(bad).isFalse();
        }
    }
}
