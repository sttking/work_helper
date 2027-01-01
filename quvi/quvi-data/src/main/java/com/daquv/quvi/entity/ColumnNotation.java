package com.daquv.quvi.entity;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 같은 값을 구분자를 넣어서도 빼서도 적는 semantic column 의 표기 — 패턴 하나 이상을 쉼표로 나열한다
 * ({@code ####-##}, {@code ###-####-#######, ###-######-#####}). {@code #} 는 값의 한 글자, 나머지는 구분자 자리다.
 *
 * <p>⛔ 구분자를 자리 없이 지우지 않는다. 그 변환은 단사가 아니라 {@code 1010-01} 과 {@code 10-1001} 이
 * 한 값이 된다. 여기서는 패턴 중 하나와 자리까지 맞는 값만 바꾸고, 맞지 않는 값은 그대로 둔다 — 바뀐 값은
 * 언제나 구분자가 없고 어느 패턴의 {@code #} 개수와 같은 길이이며, 그대로 둔 값은 구분자가 있거나 어느
 * 패턴과도 길이가 달라서 서로 겹치지 않는다. 자리 구성만 다른 두 패턴에 맞는 값끼리 같아지는 것은 의도다.
 */
public final class ColumnNotation {

    private static final char SLOT = '#';
    private static final String SEPARATORS = "-/. ";
    private static final String LIST_SEPARATOR = ",";
    // 저장 칸(notation VARCHAR(100)) 의 길이.
    private static final int MAX_LENGTH = 100;

    private ColumnNotation() {
    }

    /**
     * 빈 값은 미선언(null). 읽을 수 없는 패턴은 던진다 — 조용히 미선언으로 접으면 오타가 저작 누락으로 보인다.
     */
    public static String parse(String raw) {
        if (raw == null || raw.isBlank()) return null;
        Set<String> patterns = new LinkedHashSet<>();
        for (String piece : raw.split(LIST_SEPARATOR)) {
            if (!piece.isBlank()) patterns.add(parseOne(piece.strip()));
        }
        if (patterns.isEmpty()) return null;
        String joined = String.join(LIST_SEPARATOR + " ", patterns);
        if (joined.length() > MAX_LENGTH) {
            throw new IllegalArgumentException("Notation is longer than " + MAX_LENGTH + " characters: " + joined);
        }
        return joined;
    }

    private static String parseOne(String pattern) {
        boolean hasSeparator = false;
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == SLOT) continue;
            if (SEPARATORS.indexOf(c) < 0) {
                throw new IllegalArgumentException("Notation uses '#' for a character and only - / . or space as"
                        + " separators: " + pattern);
            }
            hasSeparator = true;
        }
        if (!hasSeparator) {
            throw new IllegalArgumentException("Notation needs at least one separator, e.g. ####-##: " + pattern);
        }
        if (pattern.charAt(0) != SLOT || pattern.charAt(pattern.length() - 1) != SLOT) {
            throw new IllegalArgumentException("Notation must start and end with '#': " + pattern);
        }
        return pattern;
    }

    /**
     * 그 값을 구분자 없는 형태로. 어느 패턴에도 맞지 않으면 null — 호출자는 원값을 그대로 둔다.
     *
     * @param notation {@link #parse} 를 통과한 값
     */
    public static String canonical(String notation, Object value) {
        String text = text(value);
        if (text == null) return null;
        for (String pattern : notation.split(LIST_SEPARATOR)) {
            String canonical = canonicalOne(pattern.strip(), text);
            if (canonical != null) return canonical;
        }
        return null;
    }

    private static String canonicalOne(String pattern, String text) {
        int slots = 0;
        for (int i = 0; i < pattern.length(); i++) {
            if (pattern.charAt(i) == SLOT) slots++;
        }
        if (text.length() == slots) {
            return hasSeparator(text) ? null : text;
        }
        if (text.length() != pattern.length()) return null;
        StringBuilder out = new StringBuilder(slots);
        for (int i = 0; i < pattern.length(); i++) {
            char c = text.charAt(i);
            boolean separator = SEPARATORS.indexOf(c) >= 0;
            if (pattern.charAt(i) == SLOT) {
                if (separator) return null;
                out.append(c);
            } else if (!separator) {
                return null;
            }
        }
        return out.toString();
    }

    private static boolean hasSeparator(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (SEPARATORS.indexOf(text.charAt(i)) >= 0) return true;
        }
        return false;
    }

    // 드라이버가 주는 값 그대로의 문자열이 아니라 사람이 읽는 표기로 — 202601 이 BIGINT·DECIMAL·DOUBLE 로
    // 오면 "202601"·"202601.0" 이 갈리고, Oracle DATE 는 시각이 붙은 Timestamp 로 온다.
    private static String text(Object value) {
        if (value == null) return null;
        if (value instanceof BigDecimal d) return d.stripTrailingZeros().toPlainString();
        if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            return d == Math.rint(d) && !Double.isInfinite(d) ? BigDecimal.valueOf(d).toBigInteger().toString() : null;
        }
        if (value instanceof Timestamp ts) return midnightDate(ts.toLocalDateTime());
        if (value instanceof LocalDateTime dt) return midnightDate(dt);
        return value.toString();
    }

    private static String midnightDate(LocalDateTime dt) {
        return dt.toLocalTime().equals(LocalTime.MIDNIGHT) ? dt.toLocalDate().toString() : null;
    }
}
