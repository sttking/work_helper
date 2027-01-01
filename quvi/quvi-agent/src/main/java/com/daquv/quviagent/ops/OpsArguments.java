package com.daquv.quviagent.ops;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.runtime.tool.ToolResponse;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;

/** 운영 도구들이 인자를 읽고 긴 응답을 창으로 자르는 같은 규칙 — 모르는 값은 무시하지 않고 거절한다. */
final class OpsArguments {

    /** 한 번에 싣는 응답 글자 수의 하한 — 읽는 모델 창의 몫이 이보다 작아도 이만큼은 싣는다. */
    static final int WINDOW = 12_000;

    private OpsArguments() {
    }

    static final class Rejected extends RuntimeException {
        Rejected(String message) {
            super(message, null, false, false);
        }
    }

    static String refused(String tool) {
        return ToolResponse.error(ToolResponse.NOT_AUTHORIZED, tool + " is read by a System Admin only");
    }

    static String text(Map<String, Object> arguments, String field) {
        Object v = arguments.get(field);
        if (v == null) {
            return null;
        }
        if (!(v instanceof String s)) {
            throw new Rejected(field + " is a string");
        }
        return s.isBlank() ? null : s.strip();
    }

    static String oneOf(String field, String value, List<String> allowed) {
        if (value == null) {
            return null;
        }
        for (String a : allowed) {
            if (a.equalsIgnoreCase(value)) {
                return a;
            }
        }
        throw new Rejected(field + " `" + value + "` is not one of " + allowed);
    }

    static Integer number(Map<String, Object> arguments, String field, Integer fallback, int min, int max) {
        Object v = arguments.get(field);
        if (v == null) {
            return fallback;
        }
        if (!(v instanceof Number n) || n.doubleValue() != Math.rint(n.doubleValue())) {
            throw new Rejected(field + " is a whole number");
        }
        long value = n.longValue();
        if (value < min || value > max) {
            throw new Rejected(field + " is " + min + " to " + max);
        }
        return (int) value;
    }

    static Boolean flag(Map<String, Object> arguments, String field) {
        Object v = arguments.get(field);
        if (v == null) {
            return null;
        }
        if (!(v instanceof Boolean b)) {
            throw new Rejected(field + " is true or false");
        }
        return b;
    }

    /** 날짜 하나나 날짜·시각 — 날짜만 있으면 {@code endOfDay} 에 따라 그날의 끝이나 처음이다. 해석한 시각을 UTC 벽시계로 준다. */
    static LocalDateTime moment(Map<String, Object> arguments, String field, ZoneId zone, boolean endOfDay) {
        String value = text(arguments, field);
        if (value == null) {
            return null;
        }
        try {
            if (value.length() <= 10) {
                LocalDate day = LocalDate.parse(value);
                return (endOfDay ? day.plusDays(1) : day).atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC)
                        .toLocalDateTime();
            }
            return LocalDateTime.parse(value).atZone(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
        } catch (DateTimeParseException e) {
            throw new Rejected(field + " `" + value + "` is not a date like 2026-09-15 or 2026-09-15T13:00:00");
        }
    }

    /** 본문이 창을 넘거나 offset 을 받았으면 JSON 글의 한 조각으로, 아니면 그대로 싣는다. */
    static String window(String view, int offset, int budgetChars, Map<String, Object> data) {
        String body;
        try {
            body = JsonMappers.DEFAULT.writeValueAsString(data);
        } catch (JsonProcessingException e) {
            return ToolResponse.error(ToolResponse.INTERNAL_ERROR, view + ": the response could not be read");
        }
        int window = Math.max(WINDOW, budgetChars);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("view", view);
        if (offset == 0 && body.length() <= window) {
            out.put("body", data);
            return ToolResponse.success(out);
        }
        if (offset >= body.length()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    "offset " + offset + " is outside the body of " + body.length() + " characters");
        }
        int to = Math.min(body.length(), offset + window);
        out.put("totalChars", body.length());
        out.put("offset", offset);
        out.put("nextOffset", to < body.length() ? to : null);
        out.put("bodyText", body.substring(offset, to));
        return ToolResponse.success(out);
    }
}
