package com.daquv.quviagent.trigger;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

import com.daquv.quviagent.words.Words;

/**
 * Spring 6칸 cron 을 사람이 읽는 말로 — 뜻이 하나로 정해지는 꼴만 옮긴다. 옮기지 못하면 null 이고 카드는 식을 그대로 보인다.
 */
final class CronSaid {

    private static final List<String> DAYS = List.of("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT");
    private static final List<String> DAY_WORDS = List.of("cron.day.SUN", "cron.day.MON", "cron.day.TUE", "cron.day.WED",
            "cron.day.THU", "cron.day.FRI", "cron.day.SAT");
    private static final int MAX_TIMES = 6;

    private CronSaid() {
    }

    static String of(String expression) {
        String[] f = expression.strip().toUpperCase(Locale.ROOT).split("\\s+");
        if (f.length != 6 || !"0".equals(f[0]) || !any(f[4])) {
            return null;
        }
        String time = times(f[1], f[2]);
        String days = days(f[3], f[5]);
        return time == null || days == null ? null : Words.say("cron.at", "days", days, "time", time);
    }

    private static boolean any(String field) {
        return "*".equals(field) || "?".equals(field);
    }

    private static String days(String dayOfMonth, String dayOfWeek) {
        if (any(dayOfMonth) && any(dayOfWeek)) {
            return Words.say("cron.everyDay");
        }
        if (any(dayOfWeek)) {
            if ("L".equals(dayOfMonth)) {
                return Words.say("cron.lastDay");
            }
            List<Integer> dates = numbers(dayOfMonth, 1, 31);
            return dates == null ? null : Words.say("cron.monthly", "days",
                    String.join(", ", dates.stream().map(d -> Words.say("cron.date", "day", d)).toList()));
        }
        // 날짜와 요일을 함께 건 식은 말로 옮기면 "또는" 으로 읽힌다 — 옮기지 않는다.
        if (!any(dayOfMonth)) {
            return null;
        }
        List<Integer> days = weekdays(dayOfWeek);
        if (days == null) {
            return null;
        }
        if (days.equals(List.of(1, 2, 3, 4, 5))) {
            return Words.say("cron.weekdays");
        }
        if (days.size() == 7) {
            return Words.say("cron.everyDay");
        }
        return Words.say("cron.weekly", "days", String.join(Words.say("cron.dayBetween"),
                days.stream().map(d -> Words.say(DAY_WORDS.get(d))).toList()));
    }

    // 월요일부터 센 차례로, 겹침 없이 — 식의 0 과 7 은 둘 다 일요일이다.
    private static List<Integer> weekdays(String field) {
        List<Integer> out = new ArrayList<>();
        for (String part : field.split(",")) {
            String[] ends = part.split("-", -1);
            Integer from = weekday(ends[0]);
            Integer to = ends.length == 1 ? from : ends.length == 2 ? weekday(ends[1]) : null;
            if (from == null || to == null) {
                return null;
            }
            // Spring 은 7 로 시작하는 범위를 0 부터 센다 — 끝의 7 은 그대로 이레째라 0-7 은 매일이다.
            int first = ends.length == 2 && from == 7 ? 0 : from;
            int last = to < first ? to + 7 : to;
            IntStream.rangeClosed(first, last).map(d -> d % 7).filter(d -> !out.contains(d)).forEach(out::add);
        }
        out.sort((a, b) -> Integer.compare((a + 6) % 7, (b + 6) % 7));
        return out;
    }

    private static Integer weekday(String name) {
        int named = DAYS.indexOf(name);
        // Spring 은 이름을 1(월)–7(일)로 읽는다 — SAT-SUN 은 이틀이다.
        return named > 0 ? Integer.valueOf(named) : named == 0 ? Integer.valueOf(7)
                : name.matches("[0-7]") ? Integer.valueOf(name) : null;
    }

    private static String times(String minute, String hour) {
        if (minute.matches("(\\*|0)/\\d{1,2}") && any(hour)) {
            int every = Integer.parseInt(minute.substring(minute.indexOf('/') + 1));
            // 60 을 나누지 못하는 간격은 정시마다 다시 세어 "n분마다" 가 아니다.
            return every > 0 && every < 60 && 60 % every == 0 ? Words.say("cron.everyMinutes", "n", every) : null;
        }
        List<Integer> minutes = numbers(minute, 0, 59);
        if (minutes == null || minutes.size() != 1) {
            return null;
        }
        String at = String.format("%02d", minutes.get(0));
        if (any(hour)) {
            return Words.say("cron.everyHour", "minute", minutes.get(0));
        }
        if (hour.matches("(\\*|0)/\\d{1,2}")) {
            int every = Integer.parseInt(hour.substring(hour.indexOf('/') + 1));
            return every > 0 && every < 24 && 24 % every == 0
                    ? Words.say("cron.everyHours", "n", every, "minute", minutes.get(0)) : null;
        }
        List<Integer> hours = numbers(hour, 0, 23);
        return hours == null || hours.size() > MAX_TIMES ? null
                : String.join(", ", hours.stream().map(h -> String.format("%02d:%s", h, at)).toList());
    }

    private static List<Integer> numbers(String field, int min, int max) {
        List<Integer> out = new ArrayList<>();
        for (String part : field.split(",")) {
            if (!part.matches("\\d{1,2}(-\\d{1,2})?")) {
                return null;
            }
            String[] ends = part.split("-");
            int from = Integer.parseInt(ends[0]);
            int to = Integer.parseInt(ends[ends.length - 1]);
            if (from < min || to > max || to < from) {
                return null;
            }
            IntStream.rangeClosed(from, to).filter(n -> !out.contains(n)).forEach(out::add);
        }
        out.sort(null);
        return out;
    }
}
