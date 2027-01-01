package com.daquv.quviagent.apps;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 글에서 호스트로 가는 {@code tools/call} 을 찾아, 그 호출의 params 객체에 literal 로 적힌 도구 이름을 읽는다.
 *
 * <p>함정: 글 전체를 JS 로 읽지 않는다 — HTML 의 글에 있는 따옴표 하나가 뒤를 모두 문자열로 만든다. 호출을 찾은 자리에서 그 객체의 끝까지만
 * 읽는다.
 */
final class DraftToolCalls {

    // request('tools/call', {…}) 의 인자이거나, 묶음 1 이 있으면 {method:'tools/call', params:{…}} 의 method 다.
    private static final Pattern METHOD = Pattern.compile("(\\bmethod\\s*['\"]?\\s*:\\s*)?(['\"`])tools/call\\2");
    private static final Pattern METHOD_VALUE = Pattern.compile("(['\"`])tools/call\\1");
    private static final Pattern PARAMS = Pattern.compile("\\bparams\\s*['\"]?\\s*:\\s*\\{");
    private static final Pattern KEY = Pattern.compile("(?:([A-Za-z_$][\\w$]*)|(['\"])([^'\"\\\\\\n]*)\\2)\\s*:");
    // 뒤에 식이 이어지는 값('List' + kind)은 계산한 이름이다.
    private static final Pattern NAME = Pattern.compile(
            "(['\"`])([A-Za-z0-9_][A-Za-z0-9_.-]{0,127})\\1(?=\\s*(?:[,}]|/[/*]))");
    // 이 글자 뒤의 / 는 나눗셈이 아니라 정규식의 시작이다.
    private static final String BEFORE_REGEX = "(,=:[!&|?{};+-*%~^>";

    private DraftToolCalls() {
    }

    static Set<String> names(String text) {
        Set<String> out = new LinkedHashSet<>();
        Matcher method = METHOD.matcher(text);
        while (method.find()) {
            int params;
            if (method.group(1) != null) {
                params = members(text, method.end(), false).values().getOrDefault("params", text.length());
            } else {
                int comma = skipBlank(text, method.end());
                params = text.startsWith(",", comma) ? skipBlank(text, comma + 1) : text.length();
            }
            if (text.startsWith("{", params)) {
                addName(text, members(text, params + 1, true), out);
            }
        }
        // params 가 method 보다 먼저 적힌 호출
        Matcher params = PARAMS.matcher(text);
        while (params.find()) {
            Members own = members(text, params.end(), true);
            Integer after = members(text, own.end() + 1, false).values().get("method");
            if (after != null && METHOD_VALUE.matcher(text).region(after, text.length()).lookingAt()) {
                addName(text, own, out);
            }
        }
        return out;
    }

    private static void addName(String text, Members params, Set<String> out) {
        Integer at = params.values().get("name");
        if (at != null) {
            Matcher name = NAME.matcher(text).region(at, text.length());
            if (name.lookingAt()) {
                out.add(name.group(2));
            }
        }
    }

    /** 객체 하나의 바로 안쪽 — 이름마다 값이 시작하는 자리, 그리고 객체를 닫는 괄호의 자리(닫히지 않으면 글의 끝). */
    private record Members(Map<String, Integer> values, int end) {
    }

    /** {@code from} 은 객체 안이다 — {@code atKey} 면 이름이 올 자리이고, 아니면 어느 값의 뒤다. */
    private static Members members(String text, int from, boolean atKey) {
        Map<String, Integer> values = new LinkedHashMap<>();
        // 재귀하지 않는다 — 괄호가 깊은 글이 스택을 넘긴다. '`' 는 템플릿의 글 안이라는 뜻이다.
        Deque<Character> open = new ArrayDeque<>();
        Matcher key = KEY.matcher(text);
        boolean keyNext = atKey;
        char before = atKey ? '{' : ')';
        int i = from;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (!open.isEmpty() && open.peek() == '`') {
                if (c == '\\') {
                    i += 2;
                } else if (text.startsWith("${", i)) {
                    open.push('}');
                    before = '{';
                    i += 2;
                } else {
                    if (c == '`') {
                        open.pop();
                        before = c;
                    }
                    i++;
                }
                continue;
            }
            int code = skipBlank(text, i);
            if (code > i) {
                i = code;
                continue;
            }
            if (keyNext && open.isEmpty()) {
                keyNext = false;
                if (key.region(i, text.length()).lookingAt()) {
                    i = skipBlank(text, key.end());
                    values.put(key.group(1) != null ? key.group(1) : key.group(3), i);
                    before = ':';
                    continue;
                }
            }
            switch (c) {
                case '\'', '"' -> i = quotedEnd(text, i);
                case '/' -> i = BEFORE_REGEX.indexOf(before) >= 0 ? regexEnd(text, i) : i + 1;
                case '`' -> {
                    open.push('`');
                    i++;
                }
                case '(', '[', '{' -> {
                    open.push(c == '(' ? ')' : c == '[' ? ']' : '}');
                    i++;
                }
                case ')', ']', '}' -> {
                    if (open.isEmpty() || open.pop() != c) {
                        return new Members(values, i);
                    }
                    i++;
                }
                default -> {
                    keyNext = c == ',' && open.isEmpty();
                    i++;
                }
            }
            before = c;
        }
        return new Members(values, text.length());
    }

    /** 빈칸과 주석을 지난 자리. */
    private static int skipBlank(String text, int from) {
        int i = from;
        while (i < text.length()) {
            if (Character.isWhitespace(text.charAt(i))) {
                i++;
            } else if (text.startsWith("//", i)) {
                int end = text.indexOf('\n', i);
                i = end < 0 ? text.length() : end;
            } else if (text.startsWith("/*", i)) {
                int end = text.indexOf("*/", i + 2);
                i = end < 0 ? text.length() : end + 2;
            } else {
                break;
            }
        }
        return i;
    }

    private static int quotedEnd(String text, int from) {
        char quote = text.charAt(from);
        for (int i = from + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == quote || c == '\n') {
                return i + 1;
            }
        }
        return text.length();
    }

    private static int regexEnd(String text, int from) {
        boolean inClass = false;
        for (int i = from + 1; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\\') {
                i++;
            } else if (c == '\n' || c == '/' && !inClass) {
                return i + 1;
            } else if (c == '[' || c == ']') {
                inClass = c == '[';
            }
        }
        return text.length();
    }
}
