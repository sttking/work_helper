package com.daquv.quvi.util;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * {@code today} 기준 상대 날짜 표현식 → 날짜 문자열. 두 소비자가 공유하는 날짜 계산의 단일 정의다
 * (gold SQL 템플릿, bookmark format field 카탈로그).
 *
 * <p><b>문법 정본은 spec 이다</b> — 여기 복제하지 말 것.
 *
 * <p><b>계약</b>: 평가 실패는 {@link IllegalArgumentException}. 호출자가 실패를 어떻게 다룰지는
 * 갈린다 — gold 는 원본 토큰을 보존하고, 보고서 경로는 치환하지 않는다. 그 분기를 여기 두지 않는
 * 이유는 한쪽 정책이 다른 쪽으로 새지 않게 하려는 것이다.
 *
 * <p><b>함정</b>: 월말은 {@code plusMonths} 의 clamp 를 그대로 탄다 — {@code today} 가 3/31 이면
 * {@code today - 1m} 은 2/28 이다. 창 길이를 보존하려는 호출자는 이 값을 다시 이동시키면 안 된다.
 */
public final class DateExpressionEvaluator {

    private static final Pattern FUNCTION = Pattern.compile("^(\\w+)\\((.*)\\)$");
    private static final Pattern BASE_EXPR = Pattern.compile("^today\\s*(?:([+-])\\s*(\\d+)\\s*([dwmy]?))?$");

    private static final DateTimeFormatter YYYYMMDD = DateTimeFormatter.ofPattern("yyyyMMdd");
    private static final DateTimeFormatter YYYY_MM_DD = DateTimeFormatter.ofPattern("yyyy-MM-dd");
    private static final DateTimeFormatter YYYYMM = DateTimeFormatter.ofPattern("yyyyMM");
    private static final DateTimeFormatter YYYY_MM = DateTimeFormatter.ofPattern("yyyy-MM");
    private static final DateTimeFormatter YYYY = DateTimeFormatter.ofPattern("yyyy");

    private DateExpressionEvaluator() {
    }

    /**
     * 토큰 1개 평가 — 자릿수 래퍼까지 적용한 최종 문자열.
     *
     * <p>자릿수는 최상위에서만 정해진다: 맨 바깥 {@code dash(...)} 가 구분자를, 그 안쪽의
     * {@code ym(...)}/{@code y(...)} 가 자릿수를 고른다. 둘 다 없으면 {@code yyyyMMdd}.
     */
    public static String evalToken(String expr, LocalDate today) {
        String inner = unwrap(expr, "dash");
        return inner != null ? format(inner, today, true) : format(expr, today, false);
    }

    private static String format(String expr, LocalDate today, boolean dash) {
        String month = unwrap(expr, "ym");
        if (month != null) {
            return evalDate(month, today).format(dash ? YYYY_MM : YYYYMM);
        }
        String year = unwrap(expr, "y");
        if (year != null) {
            // 연 단위는 구분자가 들어갈 자리가 없어 dash 여부가 값을 바꾸지 않는다.
            return evalDate(year, today).format(YYYY);
        }
        return evalDate(expr, today).format(dash ? YYYY_MM_DD : YYYYMMDD);
    }

    /** {@code name(inner)} 이면 inner, 아니면 null. */
    private static String unwrap(String expr, String name) {
        Matcher m = FUNCTION.matcher(expr.trim());
        return m.matches() && name.equals(m.group(1)) ? m.group(2).trim() : null;
    }

    /** 표현식 → 날짜. 자릿수 래퍼는 여기서 다루지 않는다(최상위 전용). */
    public static LocalDate evalDate(String expr, LocalDate today) {
        Matcher fn = FUNCTION.matcher(expr.trim());
        if (fn.matches()) {
            return applyFunction(fn.group(1), splitArgs(fn.group(2)), today);
        }
        return parseBaseExpr(expr.trim(), today);
    }

    private static LocalDate parseBaseExpr(String expr, LocalDate today) {
        Matcher m = BASE_EXPR.matcher(expr);
        if (!m.matches()) {
            throw new IllegalArgumentException("base expr 아님: " + expr);
        }
        if (m.group(1) == null) {
            return today;
        }
        int n = Integer.parseInt(m.group(2));
        if ("-".equals(m.group(1))) {
            n = -n;
        }
        switch (m.group(3)) {
            case "":
            case "d":
                return today.plusDays(n);
            case "w":
                return today.plusWeeks(n);
            case "m":
                return today.plusMonths(n);
            case "y":
                return today.plusYears(n);
            default:
                throw new IllegalArgumentException("알 수 없는 단위: " + m.group(3));
        }
    }

    private static LocalDate applyFunction(String name, List<String> args, LocalDate today) {
        switch (name) {
            case "month_start":
                return singleDate(args, today).withDayOfMonth(1);
            case "month_end":
                return singleDate(args, today).with(TemporalAdjusters.lastDayOfMonth());
            case "year_start":
                return singleDate(args, today).withDayOfYear(1);
            case "year_end":
                return singleDate(args, today).with(TemporalAdjusters.lastDayOfYear());
            case "week_start":
                return singleDate(args, today).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            case "week_end":
                return singleDate(args, today).with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY));
            case "quarter_start":
                return quarterStart(singleDate(args, today));
            case "quarter_end":
                return quarterStart(singleDate(args, today)).plusMonths(2)
                        .with(TemporalAdjusters.lastDayOfMonth());
            case "half_start": {
                requireArgs(args, 2);
                return halfStart(evalDate(args.get(0), today).getYear(), intArg(args.get(1)));
            }
            case "half_end": {
                requireArgs(args, 2);
                return halfEnd(evalDate(args.get(0), today).getYear(), intArg(args.get(1)));
            }
            case "month_first": {
                requireArgs(args, 2);
                return LocalDate.of(today.getYear() + intArg(args.get(0)), intArg(args.get(1)), 1);
            }
            case "month_last": {
                requireArgs(args, 2);
                return LocalDate.of(today.getYear() + intArg(args.get(0)), intArg(args.get(1)), 1)
                        .with(TemporalAdjusters.lastDayOfMonth());
            }
            default:
                throw new IllegalArgumentException("알 수 없는 함수: " + name);
        }
    }

    private static LocalDate quarterStart(LocalDate date) {
        return LocalDate.of(date.getYear(), ((date.getMonthValue() - 1) / 3) * 3 + 1, 1);
    }

    private static LocalDate halfStart(int year, int half) {
        if (half == 1) return LocalDate.of(year, 1, 1);
        if (half == 2) return LocalDate.of(year, 7, 1);
        throw new IllegalArgumentException("half 는 1 또는 2: " + half);
    }

    private static LocalDate halfEnd(int year, int half) {
        if (half == 1) return LocalDate.of(year, 6, 30);
        if (half == 2) return LocalDate.of(year, 12, 31);
        throw new IllegalArgumentException("half 는 1 또는 2: " + half);
    }

    private static LocalDate singleDate(List<String> args, LocalDate today) {
        requireArgs(args, 1);
        return evalDate(args.get(0), today);
    }

    private static int intArg(String s) {
        return Integer.parseInt(s.trim());
    }

    private static void requireArgs(List<String> args, int n) {
        if (args.size() != n) {
            throw new IllegalArgumentException("인자 " + n + "개 필요, 받음: " + args.size());
        }
    }

    /** depth-0 콤마로만 분리 (중첩 함수 인자의 콤마는 보존). */
    private static List<String> splitArgs(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.trim().isEmpty()) {
            return out;
        }
        int depth = 0;
        int start = 0;
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '(') {
                depth++;
            } else if (c == ')') {
                depth--;
            } else if (c == ',' && depth == 0) {
                out.add(raw.substring(start, i));
                start = i + 1;
            }
        }
        out.add(raw.substring(start));
        return out;
    }
}
