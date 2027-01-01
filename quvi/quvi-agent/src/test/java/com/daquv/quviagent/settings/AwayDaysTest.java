package com.daquv.quviagent.settings;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;

/**
 * invariant — a person is away from the start of the first day to the end of the last day of each stretch they said, on the
 * clock of the time zone those days are counted in.
 *
 * Rule: ASK-I8
 */
class AwayDaysTest {

    private static final String TWO = "2027-01-04~2027-01-08, 2027-02-01~2027-02-01";

    private static boolean away(String value, String at) {
        Instant instant = OffsetDateTime.parse(at).toInstant();
        return AwayDays.covers(value, ZoneId.of("Asia/Seoul"), instant);
    }

    @Test
    void theFirstAndTheLastDayAreWhole() {
        assertThat(away(TWO, "2027-01-03T23:59:59+09:00")).isFalse();
        assertThat(away(TWO, "2027-01-04T00:00:00+09:00")).isTrue();
        assertThat(away(TWO, "2027-01-08T23:59:59+09:00")).isTrue();
        assertThat(away(TWO, "2027-01-09T00:00:00+09:00")).isFalse();
        assertThat(away(TWO, "2027-02-01T12:00:00+09:00")).as("one day").isTrue();
    }

    @Test
    void theDaysAreThoseOfTheZoneGivenWithThem() {
        assertThat(away("2027-01-04~2027-01-04 America/New_York", "2027-01-04T10:00:00+09:00")).isFalse();
        assertThat(away("2027-01-04~2027-01-04 America/New_York", "2027-01-05T10:00:00+09:00")).isTrue();
    }

    @Test
    void whatIsNotAStretchOfDaysIsNotKept() {
        assertThat(AwayDays.valid(TWO + " Asia/Seoul")).isTrue();
        for (String bad : new String[] {"", "next week", "2027-01-08~2027-01-04", "2027-02-30~2027-03-01", "2027-01-04",
                "2027-01-04~2027-01-08 Seoul", TWO + ", ".repeat(200)}) {
            assertThat(AwayDays.valid(bad)).as(bad).isFalse();
        }
    }
}
