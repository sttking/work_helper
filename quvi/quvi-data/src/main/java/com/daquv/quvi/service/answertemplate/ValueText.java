package com.daquv.quvi.service.answertemplate;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.time.temporal.Temporal;
import java.util.Date;
import java.util.List;

import com.daquv.quvi.config.bootstrap.SeedPromptLanguage;
import com.daquv.quvi.util.JsonMappers;
import com.daquv.quvi.util.TemporalDisplay;
import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * 값 → 사용자 문장에 실리는 문자열.
 *
 * <p><b>계약</b>: 날짜·시각 셀은 {@code JsonMappers.DATE_AS_STRING} 을 통과한 ISO 표기로 내려간다.
 * 옛 경로는 그 매퍼로 직렬화된 문자열을 파이썬에 넘겼으므로, 같은 매퍼를 태워야 사용자가 보던
 * 문자열이 유지된다 — {@code Timestamp.toString()} 을 쓰면 조용히 갈린다.
 */
final class ValueText {

    /** 값 목록을 문장에 실을 때 이 개수를 넘으면 "…등 n개" 로 접는다. */
    private static final int NATURAL_LIST_LIMIT = 5;

    private ValueText() {
    }

    /** 목록은 한국어 판 문구로 접힌다 — 사용자 문장에 싣는 값은 언어를 받는 쪽으로 만든다. */
    static String text(Object value) {
        return text(value, SeedPromptLanguage.KOREAN);
    }

    /** @param language {@link SeedPromptLanguage#code()} — 목록을 접는 문구만 이것을 따른다. null 이면 한국어 */
    static String text(Object value, String language) {
        if (value == null) {
            return "None";
        }
        if (value instanceof String text) {
            return text;
        }
        if (value instanceof Boolean flag) {
            return flag ? "True" : "False";
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (value instanceof BigInteger integer) {
            return integer.toString();
        }
        if (value instanceof Double number) {
            return floatText(number);
        }
        if (value instanceof List<?> items) {
            return naturalList(items, language);
        }
        if (isTemporal(value)) {
            return isoText(value);
        }
        return String.valueOf(value);
    }

    static String repr(Object value, String language) {
        if (value instanceof String text) {
            return "'" + text.replace("\\", "\\\\").replace("'", "\\'") + "'";
        }
        return text(value, language);
    }

    static String ascii(Object value, String language) {
        String rendered = repr(value, language);
        StringBuilder escaped = new StringBuilder(rendered.length());
        rendered.codePoints().forEach(codePoint -> {
            if (codePoint < 128) {
                escaped.appendCodePoint(codePoint);
            } else if (codePoint <= 0xFFFF) {
                escaped.append(String.format("\\u%04x", codePoint));
            } else {
                escaped.append(String.format("\\U%08x", codePoint));
            }
        });
        return escaped.toString();
    }

    /** 빈 셀(null·NaN)은 뺀다 — 문장에 {@code None} 이 끼면 안 되고, 개수도 실린 값만 센다. */
    static String naturalList(List<?> items, String language) {
        List<?> present = items.stream().filter(item -> !isMissing(item)).toList();
        if (present.size() <= NATURAL_LIST_LIMIT) {
            return join(present, present.size(), language);
        }
        String shown = join(present, NATURAL_LIST_LIMIT, language);
        return language == null || SeedPromptLanguage.KOREAN.equals(language)
                ? shown + "...등 " + present.size() + "개"
                : shown + " and " + (present.size() - NATURAL_LIST_LIMIT) + " more";
    }

    private static String join(List<?> items, int count, String language) {
        StringBuilder joined = new StringBuilder();
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                joined.append(", ");
            }
            joined.append(text(items.get(i), language));
        }
        return joined.toString();
    }

    private static boolean isMissing(Object value) {
        return value == null || value instanceof Double number && Double.isNaN(number);
    }

    static boolean isTemporal(Object value) {
        return value instanceof Date || value instanceof Temporal;
    }

    /**
     * 부동소수 표기 — Java 의 {@code 1.0E16} 대신 {@code 1e+16} 을 낸다.
     *
     * <p>둘 다 왕복 가능한 최단 표현이라 자릿수는 같고 표기만 다르다. 지수 표기로 넘어가는 경계
     * (지수 &lt; -4 또는 ≥ 16)까지 옛 경로(파이썬)를 따른다.
     */
    private static String floatText(double value) {
        if (Double.isNaN(value)) {
            return "nan";
        }
        if (Double.isInfinite(value)) {
            return value > 0 ? "inf" : "-inf";
        }
        String shortest = Double.toString(value);
        int marker = shortest.indexOf('E');
        if (marker < 0) {
            return shortest;
        }
        String mantissa = shortest.substring(0, marker);
        int exponent = Integer.parseInt(shortest.substring(marker + 1));
        if (exponent >= -4 && exponent < 16) {
            // 지수 표기를 편 값에는 소수점이 없을 수 있다 — 부동소수는 늘 소수점을 달고 나가야
            // 정수와 구분된다(1e15 는 1000000000000000 이 아니라 1000000000000000.0).
            String plain = new BigDecimal(shortest).stripTrailingZeros().toPlainString();
            return plain.indexOf('.') < 0 ? plain + ".0" : plain;
        }
        mantissa = mantissa.endsWith(".0") ? mantissa.substring(0, mantissa.length() - 2) : mantissa;
        return mantissa + "e" + (exponent < 0 ? "-" : "+")
                + (Math.abs(exponent) < 10 ? "0" : "") + Math.abs(exponent);
    }

    private static String isoText(Object value) {
        try {
            // mapper 에 시간대가 없어 Timestamp 를 그대로 주면 KST 자정이 전날 15:00Z 로 나간다.
            String serialized = JsonMappers.DATE_AS_STRING.writeValueAsString(TemporalDisplay.wallClock(value));
            return serialized.length() >= 2 && serialized.startsWith("\"")
                    ? serialized.substring(1, serialized.length() - 1) : serialized;
        } catch (JsonProcessingException e) {
            return String.valueOf(value);
        }
    }
}
