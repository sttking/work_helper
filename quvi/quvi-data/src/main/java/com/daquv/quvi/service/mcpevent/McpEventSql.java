package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventCondition;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 조건 SQL 의 {@code :이름} 자리 — 읽기와 채우기. 따옴표 안·주석 안·{@code ::} cast 는 자리가 아니다.
 *
 * <p>값은 문장에 literal 로 들어간다(DB 마다 bind 를 받는 길이 달라 관문을 지나는 문장이 한 벌이어야 한다). 그래서 type 별로
 * 모양을 검사한 뒤에만 넣는다 — 숫자는 숫자로 읽히는 것만, 날짜는 {@code YYYY-MM-DD} 만, 글은 작은따옴표를 겹쳐 싼다. ANSI literal
 * 이라 어느 DB 에서나 같다.
 */
public final class McpEventSql {

    private static final int MAX_NUMBER_TEXT = 100;
    private static final int MAX_NUMBER_DIGITS = 38;

    private McpEventSql() {}

    /** SQL 에 나오는 자리 이름, 처음 나온 순서대로. */
    public static List<String> bindNames(String sql) {
        Set<String> names = new LinkedHashSet<>();
        scan(sql, (name, start, end) -> names.add(name));
        return new ArrayList<>(names);
    }

    /** SELECT(또는 WITH) 문장 하나인가. 끝의 {@code ;} 하나는 받는다. */
    public static boolean isSingleSelect(String sql) {
        if (sql == null) return false;
        String code = stripped(sql).trim();
        if (code.endsWith(";")) code = code.substring(0, code.length() - 1).trim();
        if (code.contains(";")) return false;
        String head = code.length() >= 6 ? code.substring(0, 6).toUpperCase(Locale.ROOT) : code.toUpperCase(Locale.ROOT);
        return head.startsWith("SELECT") || head.startsWith("WITH");
    }

    /**
     * 자리를 값으로 채운 문장. 인자가 없으면 기본값, 둘 다 없으면 거절이다.
     *
     * @throws IllegalArgumentException 값이 없거나 type 에 맞지 않을 때 — 메시지는 client 에게 그대로 간다
     */
    public static String bind(String sql, List<McpEventCondition.Parameter> parameters, Map<String, Object> arguments) {
        StringBuilder out = new StringBuilder();
        int[] last = {0};
        scan(sql, (name, start, end) -> {
            McpEventCondition.Parameter p = parameters.stream().filter(x -> name.equals(x.getName())).findFirst()
                    .orElseThrow(() -> new IllegalArgumentException("`:" + name + "` has no subscription argument definition"));
            Object value = arguments == null ? null : arguments.get(name);
            if (value == null || (value instanceof String s && s.isBlank())) {
                value = p.getDefaultValue() == null || p.getDefaultValue().isBlank() ? null : p.getDefaultValue();
            }
            if (value == null) {
                throw new IllegalArgumentException("argument `" + name + "` is required");
            }
            out.append(sql, last[0], start).append(literal(p, value));
            last[0] = end;
        });
        out.append(sql.substring(last[0]));
        return out.toString();
    }

    /**
     * 숫자로 읽히고 평문으로 펼쳐도 작은 값만 돌려준다.
     *
     * @throws NumberFormatException 숫자가 아니거나 자릿수·소수 자리가 범위를 벗어날 때
     */
    public static BigDecimal number(String text) {
        // why: 1E999999999 는 작은 값이지만 toPlainString 은 0 을 모두 펼쳐 10억 자 문자열을 만든다.
        if (text.length() > MAX_NUMBER_TEXT) throw new NumberFormatException("number too long");
        BigDecimal value = new BigDecimal(text);
        if (value.scale() > MAX_NUMBER_DIGITS || (long) value.precision() - value.scale() > MAX_NUMBER_DIGITS) {
            throw new NumberFormatException("number out of range");
        }
        return value;
    }

    /** 한 값이 이 자리의 type 에 맞는가 — 구독할 때 미리 본다. */
    public static String literal(McpEventCondition.Parameter p, Object value) {
        McpEventCondition.ParameterType type = p.getType() == null ? McpEventCondition.ParameterType.TEXT : p.getType();
        String text = String.valueOf(value).trim();
        switch (type) {
            case NUMBER:
                try {
                    // trap: 음수를 맨몸으로 두면 `-:n` 자리에 -1 이 들어가 `--1` 이 되어 그 줄 나머지가 주석이 된다.
                    BigDecimal n = number(text);
                    return n.signum() < 0 ? "(" + n.toPlainString() + ")" : n.toPlainString();
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("argument `" + p.getName() + "` must be a number");
                }
            case DATE:
                try {
                    return "DATE '" + LocalDate.parse(text) + "'";
                } catch (DateTimeParseException e) {
                    throw new IllegalArgumentException("argument `" + p.getName() + "` must be a date (YYYY-MM-DD)");
                }
            default: {
                // 따옴표 두 겹만으로는 닫히지 않는다 — MySQL·MariaDB 는 기본 sql_mode 에서 \ 가 문자열 안의 이스케이프라
                // \' 가 리터럴을 닫고 뒤가 SQL 로 돈다. 그 글자와 제어 문자는 받지 않는다.
                String raw = String.valueOf(value);
                for (int i = 0; i < raw.length(); i++) {
                    char ch = raw.charAt(i);
                    if (ch == '\\' || ch < 0x20 || ch == 0x7f) {
                        throw new IllegalArgumentException(
                                "argument `" + p.getName() + "` must not contain a backslash or a control character");
                    }
                }
                return "'" + raw.replace("'", "''") + "'";
            }
        }
    }

    private interface Visitor {
        void bind(String name, int start, int end);
    }

    private static void scan(String sql, Visitor visitor) {
        if (sql == null) return;
        int n = sql.length();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                i = skipQuoted(sql, i, c);
            } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                int eol = sql.indexOf('\n', i);
                i = eol < 0 ? n : eol;
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int close = sql.indexOf("*/", i + 2);
                i = close < 0 ? n : close + 2;
            } else if (c == ':' && i + 1 < n && sql.charAt(i + 1) == ':') {
                i += 2; // PostgreSQL cast
            } else if (c == ':' && i + 1 < n && isNameStart(sql.charAt(i + 1))
                    && (i == 0 || !isNamePart(sql.charAt(i - 1)))) {
                int j = i + 1;
                while (j < n && isNamePart(sql.charAt(j))) j++;
                visitor.bind(sql.substring(i + 1, j), i, j);
                i = j;
            } else {
                i++;
            }
        }
    }

    private static int skipQuoted(String sql, int start, char quote) {
        int i = start + 1;
        while (i < sql.length()) {
            if (sql.charAt(i) == quote) {
                if (i + 1 < sql.length() && sql.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return sql.length();
    }

    // 주석·따옴표를 뺀 code — 문장 수를 셀 때 따옴표 안의 ; 를 세지 않으려고.
    private static String stripped(String sql) {
        StringBuilder out = new StringBuilder();
        int n = sql.length();
        int i = 0;
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"' || c == '`') {
                int end = skipQuoted(sql, i, c);
                out.append(' ');
                i = end;
            } else if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                int eol = sql.indexOf('\n', i);
                i = eol < 0 ? n : eol;
            } else if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int close = sql.indexOf("*/", i + 2);
                i = close < 0 ? n : close + 2;
                out.append(' ');
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    private static boolean isNameStart(char c) {
        return Character.isLetter(c) || c == '_';
    }

    private static boolean isNamePart(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }
}
