package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Identifier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 두 식이 <b>같은 것을 가리키는가</b>를 묻는 키 — 표현 차이를 접은 트리 덤프.
 *
 * <p>접는 것은 셋뿐이다: 컬럼의 한정자(별칭은 질의마다 사람이 고른 것이라 정체가 아니다) ·
 * 인용하지 않은 식별자의 대소문자(방언이 접는다) · 공백과 줄바꿈(트리에 없다). 그 밖은 접지 않는다 —
 * 특히 <b>문자열 리터럴은 손대지 않는다</b>. {@code '매출 원가'} 와 {@code '매출원가'} 는 다른 값이다.
 *
 * <p>⛔ 이 일을 SQL 텍스트에 정규식으로 하면 세 가지가 조용히 틀린다: 한글·인용 별칭은
 * {@code \\b\\w+\\.} 에 걸리지 않아 한정자가 남고, 공백 제거가 리터럴 안까지 들어가 다른 값을 같게 만들고,
 * 소문자 접기가 인용 식별자까지 접어 다른 컬럼을 같게 만든다.
 *
 * <p>{@link AstDump} 와 혼동하지 말 것 — 그쪽은 상류 sqlglot 과 한 글자도 달라지면 안 되는 <b>기록</b>
 * 형식이라 아무것도 접지 않는다. 이쪽은 접는 것이 일이라 파이썬 짝이 없다.
 */
public final class ComparisonKey {

    /** 컬럼의 한정자 — {@code a.b.c.d} 가 안쪽부터 갈라 드는 자리와, 그보다 긴 관계 경로의 앞쪽. */
    private static final Set<String> QUALIFIERS = Set.of("table", "db", "catalog", "outer");

    /** 원문이 말했을 때만 채워지는 인자 — 같은 트리의 다른 표현이라 키에 넣지 않는다. */
    private static final Set<String> OMITTED = Set.of("nulls_first");

    private ComparisonKey() {
    }

    public static String of(Expression node, Dialect dialect) {
        StringBuilder out = new StringBuilder();
        write(node, dialect, out);
        return out.toString();
    }

    private static void write(Object value, Dialect dialect, StringBuilder out) {
        if (value instanceof Identifier identifier) {
            // quoted 는 인쇄하지 않는다 — 인용 여부가 아니라 접은 뒤의 이름이 정체다.
            out.append("(Identifier this=\"").append(fold(identifier, dialect)).append("\")");
            return;
        }
        if (value instanceof Expression node) {
            out.append('(').append(node.kind());
            Map<String, Object> args = node.args();
            List<String> keys = new ArrayList<>(args.keySet());
            Collections.sort(keys);
            for (String key : keys) {
                if (node instanceof Column && QUALIFIERS.contains(key)) continue;
                Object arg = args.get(key);
                if (arg == null || OMITTED.contains(key)
                        || (arg instanceof List<?> items && items.isEmpty())) {
                    continue;
                }
                out.append(' ').append(key).append('=');
                write(arg, dialect, out);
            }
            out.append(')');
            return;
        }
        if (value instanceof List<?> items) {
            out.append('[');
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) out.append(' ');
                write(items.get(i), dialect, out);
            }
            out.append(']');
            return;
        }
        if (value instanceof Boolean bool) {
            out.append(bool ? "true" : "false");
            return;
        }
        out.append('"').append(escape(String.valueOf(value))).append('"');
    }

    /** 이 방언에서 그 식별자가 가리키는 이름 — 인용한 것은 쓰인 그대로다. */
    static String fold(Identifier identifier, Dialect dialect) {
        String name = identifier.name();
        if (name == null || identifier.quoted()) return name == null ? "" : name;
        return switch (dialect.unquotedFolding()) {
            case LOWER -> name.toLowerCase(Locale.ROOT);
            case UPPER -> name.toUpperCase(Locale.ROOT);
            case NONE -> name;
        };
    }

    private static String escape(String text) {
        StringBuilder out = new StringBuilder(text.length() + 2);
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
