package com.daquv.quvi.sqlast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 트리를 정규 문자열로. 골든의 기록 형식이자 상류 sqlglot 과의 대조 형식이라,
 * <b>파이썬 쪽 짝({@code script/sqlast_port/ast_dump.py})과 한 글자도 달라지면 안 된다.</b>
 * 형식을 고치면 둘을 같이 고치고 골든을 다시 만든다.
 *
 * <p>정규화 규칙 셋 — 둘 중 하나만 지켜도 diff 가 거짓 불일치를 낸다:
 * <ol>
 *   <li>인자 키를 <b>이름순</b>으로 낸다. 삽입 순서는 두 구현이 같을 이유가 없다.</li>
 *   <li>값이 없는 인자(null·빈 리스트)는 <b>인쇄하지 않는다</b>. 상류는 {@code None} 을 남기고
 *       우리는 키를 지우는데, 그 차이가 트리의 차이는 아니다.</li>
 *   <li>불리언은 {@code true}/{@code false} 로 낸다(파이썬의 {@code True} 가 아니다).</li>
 * </ol>
 */
public final class AstDump {

    private AstDump() {
    }

    /**
     * 대조에서 빼는 인자. <b>파이썬 짝의 {@code _UPSTREAM_ONLY} 와 같은 목록이어야 한다.</b>
     *
     * <p>{@code nulls_first} 는 상류가 방언 기본값으로 채우고 우리는 원문이 말했을 때만 기록한다 —
     * 같은 트리의 다른 표현이라 대조에 넣으면 상수 잡음이 진짜 어긋남을 덮는다.
     */
    private static final Set<String> OMITTED = Set.of("nulls_first");

    public static String of(Expression node) {
        StringBuilder out = new StringBuilder();
        write(node, out);
        return out.toString();
    }

    private static void write(Object value, StringBuilder out) {
        if (value instanceof Expression node) {
            out.append('(').append(node.kind());
            List<String> keys = new ArrayList<>(node.args().keySet());
            Collections.sort(keys);
            Map<String, Object> args = node.args();
            for (String key : keys) {
                Object arg = args.get(key);
                if (arg == null || OMITTED.contains(key)
                        || (arg instanceof List<?> items && items.isEmpty())) {
                    continue;
                }
                out.append(' ').append(key).append('=');
                write(arg, out);
            }
            out.append(')');
        } else if (value instanceof List<?> items) {
            out.append('[');
            for (int i = 0; i < items.size(); i++) {
                if (i > 0) {
                    out.append(' ');
                }
                write(items.get(i), out);
            }
            out.append(']');
        } else if (value instanceof Boolean bool) {
            out.append(bool ? "true" : "false");
        } else {
            out.append('"').append(escape(value.toString())).append('"');
        }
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
