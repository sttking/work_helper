package com.daquv.quviagent.askorder;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Set;

/** 기다리는 시간을 센다 — 근무 시간만 세는 단계는 그 시간대의 근무 요일과 시각 안에서만, 공휴일이 아닌 날에만 흐른다. 시각은 모두 UTC 벽시계다. */
final class WorkClock {

    // 아주 짧은 근무 시간에 아주 긴 기다림을 적어도 셈이 끝나게 한다.
    private static final int HORIZON_DAYS = 3_660;

    private WorkClock() {
    }

    /** 그 단계를 물을 수 있는 가장 이른 때. */
    static LocalDateTime earliest(WaitCounts counts, AskOrder.WorkHours hours, Set<LocalDate> holidays,
                                  LocalDateTime now) {
        return counts == WaitCounts.WORK ? count(hours, holidays, now, 0) : now;
    }

    /** {@code from} 부터 {@code minutes} 가 흐른 때. */
    static LocalDateTime after(WaitCounts counts, AskOrder.WorkHours hours, Set<LocalDate> holidays,
                               LocalDateTime from, int minutes) {
        return counts == WaitCounts.WORK ? count(hours, holidays, from, minutes) : from.plusMinutes(minutes);
    }

    private static LocalDateTime count(AskOrder.WorkHours hours, Set<LocalDate> holidays, LocalDateTime from, int minutes) {
        ZoneId zone = ZoneId.of(hours.zone());
        LocalDate first = from.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toLocalDate();
        long left = minutes * 60_000L;
        for (int i = 0; i < HORIZON_DAYS; i++) {
            LocalDate day = first.plusDays(i);
            if (!hours.days().contains(day.getDayOfWeek()) || holidays.contains(day)) {
                continue;
            }
            LocalDateTime opens = utc(day, hours.from(), zone);
            LocalDateTime closes = utc(day, hours.to(), zone);
            LocalDateTime begins = from.isAfter(opens) ? from : opens;
            long open = ChronoUnit.MILLIS.between(begins, closes);
            if (open <= 0) {
                continue;
            }
            if (left <= open) {
                return begins.plus(left, ChronoUnit.MILLIS);
            }
            left -= open;
        }
        return from.plusDays(HORIZON_DAYS);
    }

    // 벽시계의 시각이다 — 하루가 24시간이 아닌 날에도 9시는 9시다.
    private static LocalDateTime utc(LocalDate day, int minuteOfDay, ZoneId zone) {
        return day.atStartOfDay().plusMinutes(minuteOfDay).atZone(zone).withZoneSameInstant(ZoneOffset.UTC)
                .toLocalDateTime();
    }
}
