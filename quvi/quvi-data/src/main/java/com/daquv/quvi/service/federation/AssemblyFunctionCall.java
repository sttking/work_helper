package com.daquv.quvi.service.federation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 조립 SQL 안의 표 함수 호출 하나 — {@code LOGISTIC_FIT(t, y := 'y', x := ['a', 'b'])}. 함수마다 받는 인자는
 * {@link AssemblyFunctions} 가 정한다.
 *
 * <p>{@code start}·{@code end} 는 원문의 문자 위치다(함수 이름의 첫 글자부터 닫는 괄호 다음까지). 입력은 보관 표 이름
 * ({@code table}) 이거나 괄호로 감싼 SELECT({@code query}) 이고 둘 중 하나만 선다. 인자 값은 {@code String} 또는
 * {@code List<String>} 이고 이름은 소문자다.
 */
public record AssemblyFunctionCall(String function, int start, int end, String table, String query,
                                   Map<String, Object> args) {

    public static final String LOGISTIC_FIT = "LOGISTIC_FIT";
    public static final String LINEAR_FIT = "LINEAR_FIT";
    public static final String COX_FIT = "COX_FIT";
    public static final String KMEANS_FIT = "KMEANS_FIT";

    static final Set<String> FUNCTIONS = Set.of(LOGISTIC_FIT, LINEAR_FIT, COX_FIT, KMEANS_FIT);

    public static boolean isFunction(String name) {
        return name != null && FUNCTIONS.contains(name.toUpperCase(Locale.ROOT));
    }

    /**
     * 문자열·따옴표 식별자·주석 안의 이름은 호출이 아니다. 점 뒤의 이름(한정된 이름)과 괄호가 뒤따르지 않는 이름도 아니다.
     *
     * @throws AssemblyFunctionRefusal 함수 이름 뒤 괄호나 인자가 읽히지 않을 때
     */
    public static List<AssemblyFunctionCall> find(String sql) {
        List<AssemblyFunctionCall> calls = new ArrayList<>();
        if (sql == null) {
            return calls;
        }
        int n = sql.length();
        int i = 0;
        char previous = ' ';
        while (i < n) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"') {
                i = skipQuoted(sql, i, c);
                previous = c;
                continue;
            }
            if (c == '-' && i + 1 < n && sql.charAt(i + 1) == '-') {
                int eol = sql.indexOf('\n', i);
                i = eol < 0 ? n : eol;
                continue;
            }
            if (c == '/' && i + 1 < n && sql.charAt(i + 1) == '*') {
                int close = sql.indexOf("*/", i + 2);
                i = close < 0 ? n : close + 2;
                continue;
            }
            if (Character.isLetter(c) || c == '_') {
                int wordEnd = i;
                while (wordEnd < n && (Character.isLetterOrDigit(sql.charAt(wordEnd)) || sql.charAt(wordEnd) == '_')) {
                    wordEnd++;
                }
                String word = sql.substring(i, wordEnd).toUpperCase(Locale.ROOT);
                int open = skipSpace(sql, wordEnd);
                if (FUNCTIONS.contains(word) && previous != '.' && open < n && sql.charAt(open) == '(') {
                    int close = matchingParen(sql, open, word);
                    calls.add(parse(word, i, close + 1, sql.substring(open + 1, close)));
                    i = close + 1;
                    previous = ')';
                    continue;
                }
                i = wordEnd;
                previous = sql.charAt(wordEnd - 1);
                continue;
            }
            if (!Character.isWhitespace(c)) {
                previous = c;
            }
            i++;
        }
        return calls;
    }

    private static AssemblyFunctionCall parse(String function, int start, int end, String body) {
        List<String> parts = splitTopLevel(body, function);
        if (parts.isEmpty() || parts.get(0).isBlank()) {
            throw invalid(function, "the first argument is its input — a loadedTable name returned by an "
                    + "ExecuteSql call with load=true, or a SELECT over such names in parentheses");
        }
        String first = parts.get(0).strip();
        String table = null;
        String query = null;
        if (first.startsWith("(") && first.endsWith(")")) {
            query = first.substring(1, first.length() - 1).strip();
            if (!query.regionMatches(true, 0, "SELECT", 0, 6) && !query.regionMatches(true, 0, "WITH", 0, 4)) {
                throw invalid(function, "the parenthesized input must be a SELECT");
            }
        } else if (operatorAt(first) >= 0) {
            throw invalid(function, "the first argument is the input, without a name — "
                    + function + "(loaded_table, …) or " + function + "((SELECT …), …)");
        } else {
            table = scalar(first, function);
        }
        Map<String, Object> args = new LinkedHashMap<>();
        for (String part : parts.subList(1, parts.size())) {
            String p = part.strip();
            int op = operatorAt(p);
            if (op < 0) {
                throw invalid(function, "'" + p + "' has no name — write name := value");
            }
            String name = p.substring(0, op).strip().toLowerCase(Locale.ROOT);
            int width = p.startsWith(":=", op) || p.startsWith("=>", op) ? 2 : 1;
            String raw = p.substring(op + width).strip();
            if (name.isEmpty() || raw.isEmpty()) {
                throw invalid(function, "'" + p + "' needs both a name and a value");
            }
            if (args.containsKey(name)) {
                throw invalid(function, "'" + name + "' is given twice");
            }
            args.put(name, raw.startsWith("[") ? list(raw, function) : scalar(raw, function));
        }
        return new AssemblyFunctionCall(function, start, end, table, query, args);
    }

    // := 와 => 를 먼저 본다 — = 만 보면 := 의 : 가 이름에 남는다.
    private static int operatorAt(String part) {
        for (int i = 0; i < part.length(); i++) {
            char c = part.charAt(i);
            if (c == '\'' || c == '"') {
                i = skipQuoted(part, i, c) - 1;
                continue;
            }
            if (c == '[') {
                return -1;
            }
            if (c == ':' && i + 1 < part.length() && part.charAt(i + 1) == '=') {
                return i;
            }
            if (c == '=') {
                return i;
            }
        }
        return -1;
    }

    private static List<String> list(String raw, String function) {
        if (!raw.endsWith("]")) {
            throw invalid(function, "a list is written ['a', 'b'] — " + raw);
        }
        List<String> items = new ArrayList<>();
        for (String item : splitTopLevel(raw.substring(1, raw.length() - 1), function)) {
            if (!item.isBlank()) {
                items.add(scalar(item.strip(), function));
            }
        }
        return items;
    }

    private static String scalar(String raw, String function) {
        if (raw.length() >= 2 && (raw.charAt(0) == '\'' || raw.charAt(0) == '"')
                && raw.charAt(raw.length() - 1) == raw.charAt(0)) {
            String q = String.valueOf(raw.charAt(0));
            return raw.substring(1, raw.length() - 1).replace(q + q, q);
        }
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (!(Character.isLetterOrDigit(c) || c == '_' || c == '-' || c == '.')) {
                throw invalid(function, "'" + raw + "' is not a name or a quoted value");
            }
        }
        return raw;
    }

    private static List<String> splitTopLevel(String body, String function) {
        List<String> parts = new ArrayList<>();
        int depth = 0;
        int from = 0;
        for (int i = 0; i < body.length(); i++) {
            char c = body.charAt(i);
            if (c == '\'' || c == '"') {
                i = skipQuoted(body, i, c) - 1;
            } else if (c == '(' || c == '[') {
                depth++;
            } else if (c == ')' || c == ']') {
                depth--;
            } else if (c == ',' && depth == 0) {
                parts.add(body.substring(from, i));
                from = i + 1;
            }
        }
        if (depth != 0) {
            throw invalid(function, "brackets do not close");
        }
        parts.add(body.substring(from));
        return parts;
    }

    private static int matchingParen(String sql, int open, String function) {
        int depth = 0;
        for (int i = open; i < sql.length(); i++) {
            char c = sql.charAt(i);
            if (c == '\'' || c == '"') {
                i = skipQuoted(sql, i, c) - 1;
            } else if (c == '(') {
                depth++;
            } else if (c == ')' && --depth == 0) {
                return i;
            }
        }
        throw invalid(function, "the parenthesis after " + function + " does not close");
    }

    /** @return 닫는 따옴표 다음 위치. 겹친 따옴표({@code ''})는 글자다 */
    private static int skipQuoted(String s, int at, char quote) {
        int i = at + 1;
        while (i < s.length()) {
            if (s.charAt(i) == quote) {
                if (i + 1 < s.length() && s.charAt(i + 1) == quote) {
                    i += 2;
                    continue;
                }
                return i + 1;
            }
            i++;
        }
        return s.length();
    }

    private static int skipSpace(String s, int at) {
        int i = at;
        while (i < s.length() && Character.isWhitespace(s.charAt(i))) {
            i++;
        }
        return i;
    }

    private static AssemblyFunctionRefusal invalid(String function, String message) {
        return new AssemblyFunctionRefusal(AssemblyFunctionRefusal.INVALID_CALL, function + ": " + message);
    }
}
