package com.daquv.quviagent.runtime.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.support.JsonMappers;

/**
 * 도구가 밝히지 않은 인자로 부른 호출을 가려낸다. 그런 인자를 조용히 넘기면 도구는 나머지로 일을 하고 성공을 답한다 — 줄을 넣고 값을
 * 쓰라는 부름이 있던 줄을 덮는다. 이름을 잘못 쓴 때와, 모델이 든 도구 정의가 이 서버의 것과 다른 판인 때(배포를 걸친 대화)가 그렇다.
 * 뒤의 것은 다시 물어도 옛 정의가 나올 수 있어(Claude Code 는 찾아 불러온 정의를 대화에 적어 두고 쓴다), 거절이 지금의 정의를 싣는다.
 */
public final class DeclaredArguments {

    private static final String ADDITIONAL = "additionalProperties";

    private DeclaredArguments() {
    }

    /**
     * 맨 위의 칸은 늘 막고, 안쪽 객체는 JSON Schema 대로 {@code additionalProperties} 가 false 일 때만 막는다. 값이 null 인 칸은 넘긴다 —
     * 도구가 할 일이 달라지지 않는다.
     *
     * @param schema 모델에게 낸 도구의 schema. 칸을 밝히지 않았으면 재지 않는다
     * @return 거절하는 결과, 모두 밝힌 인자면 null
     */
    public static String refusal(String tool, Map<String, Object> schema, Map<String, Object> arguments) {
        if (schema == null || arguments == null || !(schema.get("properties") instanceof Map<?, ?> properties)) {
            return null;
        }
        String unknown = unknown(properties, arguments, "");
        for (Map.Entry<String, Object> argument : arguments.entrySet()) {
            if (unknown == null && argument.getValue() != null) {
                unknown = inside(properties.get(argument.getKey()), argument.getValue(), argument.getKey());
            }
        }
        return unknown == null ? null : ToolResponse.error(ToolResponse.INVALID_ARGUMENT, tool + " takes no argument '"
                + unknown + "', so nothing was done. Its arguments are " + String.join(", ", properties.keySet().stream()
                .map(String::valueOf).sorted().toList()) + ". If you were shown others, the definition you hold is of "
                + "another version of this server; this is the one that counts now: "
                + JsonMappers.DEFAULT.valueToTree(schema) + " — call again by it if it can do all you meant. If it cannot, "
                + "say so: do not do a part of it with the rest of the arguments.");
    }

    /** {@code schema} 의 안쪽 객체까지, 칸을 밝히고 나머지를 말하지 않은 것은 나머지를 받지 않는다고 적은 것. */
    public static Map<String, Object> closed(Map<String, Object> schema) {
        Map<String, Object> out = new LinkedHashMap<>();
        schema.forEach((key, value) -> out.put(key, "properties".equals(key) && value instanceof Map<?, ?> fields
                ? closedFields(fields) : "items".equals(key) && value instanceof Map<?, ?> items ? closed(copy(items)) : value));
        if (out.get("properties") instanceof Map<?, ?>) {
            out.putIfAbsent(ADDITIONAL, false);
        }
        return out;
    }

    private static Map<String, Object> closedFields(Map<?, ?> fields) {
        Map<String, Object> out = new LinkedHashMap<>();
        fields.forEach((name, field) -> out.put(String.valueOf(name), field instanceof Map<?, ?> f ? closed(copy(f)) : field));
        return out;
    }

    private static Map<String, Object> copy(Map<?, ?> map) {
        Map<String, Object> out = new LinkedHashMap<>();
        map.forEach((key, value) -> out.put(String.valueOf(key), value));
        return out;
    }

    private static String unknown(Map<?, ?> properties, Map<?, ?> value, String path) {
        for (Map.Entry<?, ?> field : value.entrySet()) {
            if (field.getValue() != null && !properties.containsKey(field.getKey())) {
                return path + field.getKey();
            }
        }
        return null;
    }

    private static String inside(Object declared, Object value, String path) {
        if (!(declared instanceof Map<?, ?> schema)) {
            return null;
        }
        if (value instanceof List<?> items) {
            for (int i = 0; i < items.size(); i++) {
                String found = inside(schema.get("items"), items.get(i), path + "[" + i + "]");
                if (found != null) {
                    return found;
                }
            }
            return null;
        }
        if (!(value instanceof Map<?, ?> fields) || !(schema.get("properties") instanceof Map<?, ?> properties)) {
            return null;
        }
        if (Boolean.FALSE.equals(schema.get(ADDITIONAL))) {
            String found = unknown(properties, fields, path + ".");
            if (found != null) {
                return found;
            }
        }
        for (Map.Entry<?, ?> field : fields.entrySet()) {
            String found = inside(properties.get(field.getKey()), field.getValue(), path + "." + field.getKey());
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
