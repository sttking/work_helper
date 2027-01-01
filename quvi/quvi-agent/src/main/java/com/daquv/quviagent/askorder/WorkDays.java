package com.daquv.quviagent.askorder;

import java.time.DayOfWeek;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** 요일을 저장하고 주고받는 글 — {@code MON,TUE}. */
public final class WorkDays {

    private WorkDays() {
    }

    public static String code(DayOfWeek day) {
        return day.name().substring(0, 3);
    }

    public static Optional<DayOfWeek> of(String code) {
        String wanted = code.strip().toUpperCase(Locale.ROOT);
        return Stream.of(DayOfWeek.values()).filter(d -> code(d).equals(wanted) || d.name().equals(wanted)).findFirst();
    }

    static String write(Collection<DayOfWeek> days) {
        return days.stream().distinct().sorted().map(WorkDays::code).collect(Collectors.joining(","));
    }

    static List<DayOfWeek> read(String stored) {
        return Stream.of(stored.split(",")).map(WorkDays::of).flatMap(Optional::stream).toList();
    }
}
