package com.daquv.quviagent.askorder;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * invariant — a wait that counts working hours runs only inside them, over nights, weekends and a change of the clocks;
 * one that counts day and night never stops.
 *
 * Rule: ASK-I7
 */
class WorkClockTest {

    private static final AskOrder.WorkHours SEOUL = new AskOrder.WorkHours(List.of(DayOfWeek.MONDAY, DayOfWeek.TUESDAY,
            DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY), 9 * 60, 18 * 60, "Asia/Seoul");

    private static LocalDateTime utc(String local, String zone) {
        return LocalDateTime.parse(local).atZone(ZoneId.of(zone)).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private static LocalDateTime after(String from, int minutes) {
        return WorkClock.after(WaitCounts.WORK, SEOUL, Set.of(), utc(from, "Asia/Seoul"), minutes);
    }

    @Test
    void aWaitRunsOnlyInWorkingHours() {
        // 2027-01-08 은 금요일이다.
        assertThat(after("2027-01-08T16:00", 240)).isEqualTo(utc("2027-01-11T11:00", "Asia/Seoul"));
        assertThat(after("2027-01-08T09:00", 540)).as("the whole day ends with it")
                .isEqualTo(utc("2027-01-08T18:00", "Asia/Seoul"));
        assertThat(after("2027-01-09T12:00", 1)).isEqualTo(utc("2027-01-11T09:01", "Asia/Seoul"));
        assertThat(WorkClock.after(WaitCounts.ALWAYS, null, Set.of(), utc("2027-01-08T16:00", "Asia/Seoul"), 240))
                .isEqualTo(utc("2027-01-08T20:00", "Asia/Seoul"));
    }

    @Test
    void aStepWaitsForWorkToBegin() {
        assertThat(WorkClock.earliest(WaitCounts.WORK, SEOUL, Set.of(), utc("2027-01-08T18:00", "Asia/Seoul")))
                .isEqualTo(utc("2027-01-11T09:00", "Asia/Seoul"));
        assertThat(WorkClock.earliest(WaitCounts.WORK, SEOUL, Set.of(), utc("2027-01-08T10:30", "Asia/Seoul")))
                .isEqualTo(utc("2027-01-08T10:30", "Asia/Seoul"));
        LocalDateTime night = utc("2027-01-08T23:00", "Asia/Seoul");
        assertThat(WorkClock.earliest(WaitCounts.ALWAYS, SEOUL, Set.of(), night)).isEqualTo(night);
    }

    @Test
    void noWorkingTimePassesOnAHoliday() {
        // 2027-01-11 은 월요일이다.
        Set<LocalDate> holidays = Set.of(LocalDate.parse("2027-01-11"));
        assertThat(WorkClock.after(WaitCounts.WORK, SEOUL, holidays, utc("2027-01-08T16:00", "Asia/Seoul"), 240))
                .isEqualTo(utc("2027-01-12T11:00", "Asia/Seoul"));
        assertThat(WorkClock.earliest(WaitCounts.WORK, SEOUL, holidays, utc("2027-01-11T10:00", "Asia/Seoul")))
                .isEqualTo(utc("2027-01-12T09:00", "Asia/Seoul"));
        assertThat(WorkClock.after(WaitCounts.ALWAYS, SEOUL, holidays, utc("2027-01-11T10:00", "Asia/Seoul"), 60))
                .isEqualTo(utc("2027-01-11T11:00", "Asia/Seoul"));
    }

    @Test
    void nineIsNineOnTheDayTheClocksChange() {
        AskOrder.WorkHours newYork = new AskOrder.WorkHours(List.of(DayOfWeek.values()), 9 * 60, 17 * 60, "America/New_York");

        assertThat(WorkClock.after(WaitCounts.WORK, newYork, Set.of(), utc("2027-03-13T16:00", "America/New_York"), 120))
                .isEqualTo(utc("2027-03-14T10:00", "America/New_York"));
    }
}
