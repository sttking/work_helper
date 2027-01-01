package com.daquv.quviagent.scim;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;

/**
 * 목록의 {@code filter} — {@code 속성 eq "값"} 하나만 받는다(IdP 의 검증 도구가 묻는 꼴). 다른 연산자·{@code and}·{@code or} 는
 * {@code invalidFilter} 다.
 *
 * @param attribute 소문자로 접은 속성 이름
 */
record ScimFilter(String attribute, String value) {

    private static final Pattern EQ = Pattern.compile("\\s*([A-Za-z][A-Za-z0-9_.:$-]*)\\s+(?i:eq)\\s+(.+?)\\s*",
            Pattern.DOTALL);

    /** @param filter null 이면 거르지 않는다(null 을 돌려준다) */
    static ScimFilter parse(String filter, Set<String> attributes) {
        if (filter == null || filter.isBlank()) {
            return null;
        }
        String[] eq = eq(filter);
        String attribute = eq[0].toLowerCase(Locale.ROOT);
        if (!attributes.contains(attribute)) {
            throw ScimError.invalidFilter("filter supports eq on " + String.join(", ", attributes));
        }
        JsonNode value = literal(eq[1]);
        return new ScimFilter(attribute, value.isNull() ? null : value.asText());
    }

    /** {@code 속성 eq 값} 을 [속성, 값의 글자 그대로] 로 — 경로의 거르개도 이것을 쓴다. */
    static String[] eq(String expression) {
        Matcher m = EQ.matcher(expression);
        if (!m.matches()) {
            throw ScimError.invalidFilter("only attribute eq value is supported");
        }
        return new String[] {m.group(1), m.group(2)};
    }

    /** 따옴표 글({@code \"}·{@code \\} 풀기), {@code true}·{@code false}·{@code null}, 또는 수. */
    static JsonNode literal(String raw) {
        String v = raw.strip();
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            StringBuilder out = new StringBuilder();
            for (int i = 1; i < v.length() - 1; i++) {
                char c = v.charAt(i);
                if (c == '\\' && i + 1 < v.length() - 1) {
                    c = v.charAt(++i);
                } else if (c == '"') {
                    throw ScimError.invalidFilter("a quote inside a value is escaped as \\\"");
                }
                out.append(c);
            }
            return JsonNodeFactory.instance.textNode(out.toString());
        }
        switch (v.toLowerCase(Locale.ROOT)) {
            case "true":
                return JsonNodeFactory.instance.booleanNode(true);
            case "false":
                return JsonNodeFactory.instance.booleanNode(false);
            case "null":
                return JsonNodeFactory.instance.nullNode();
            default:
                try {
                    return JsonNodeFactory.instance.numberNode(new BigDecimal(v));
                } catch (NumberFormatException e) {
                    throw ScimError.invalidFilter("a value is a quoted string, true, false, null or a number");
                }
        }
    }
}
