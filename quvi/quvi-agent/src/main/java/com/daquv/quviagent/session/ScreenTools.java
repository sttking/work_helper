package com.daquv.quviagent.session;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * 화면이 붙은 데이터 서버의 도구를 부를 때의 규칙 — 어느 도구를 어떤 인자로 부를 수 있는지는 서버가 그 도구에 밝힌 MCP 표준의 표시
 * ({@code _meta.ui.visibility} 의 {@code app}, {@code inputSchema})만 정한다. 이 면은 서버의 도구 이름을 모른다.
 *
 * <p>결과 하나를 가리키는 도구({@link #onResult} — 입력 schema 가 {@code workflowId}·{@code index} 를 함께 받는다)는 화면에서 그 표의
 * 자리({@link #NODE}·{@link #TABLE})만 받는다. 서버의 좌표는 이 면이 그 자리에 저장된 표에서 읽어 채우고, 화면이 준 좌표는 받지 않는다.
 */
final class ScreenTools {

    /** 결과 하나의 자리 — 그 Workflow 의 도구 호출(줄 id)과 그 호출에서 부른 사람에게 선 표 목록의 자리. */
    static final String NODE = "node";
    static final String TABLE = "table";
    static final String WORKFLOW_ID = "workflowId";
    static final String INDEX = "index";

    private ScreenTools() {
    }

    /**
     * 화면이 부를 수 있는 도구 — 서버가 앱이 부른다고 밝힌 것만. 화면은 도구의 이름이나, 서버가 그 도구에 밝힌 자리 이름
     * ({@code _meta["com.daquv.quvi/role"]})으로 가리킨다. 이름은 서버가 적은 그대로 맞춘다.
     */
    static Optional<McpToolSpec> find(List<McpToolSpec> listed, String toolOrRole) {
        return listed.stream().filter(t -> t.callableByApp() && (t.name().equals(toolOrRole) || toolOrRole.equals(t.role())))
                .findFirst();
    }

    // 함정: 결과를 가리키는 도구가 제 인자로 node·table 을 밝히면 화면의 자리와 겹친다 — 그런 도구는 자리로 가리킬 수 없다.
    static boolean onResult(McpToolSpec spec) {
        return spec.takes(WORKFLOW_ID, INDEX);
    }

    /**
     * 화면이 보낸 {@code arguments} 의 겉모양 — 서버의 schema 없이 정할 수 있는 것만 본다: 객체이거나 없고, 맨 위의 글은 빈칸이 아니다
     * (화면은 비운 글을 싣지 않는다).
     *
     * @return 객체. 없으면 빈 객체
     */
    static ObjectNode envelope(JsonNode given) {
        if (given == null || given.isNull() || given.isMissingNode()) {
            return JsonNodeFactory.instance.objectNode();
        }
        if (!given.isObject()) {
            throw invalid("arguments is an object");
        }
        for (Map.Entry<String, JsonNode> field : (Iterable<Map.Entry<String, JsonNode>>) given::fields) {
            if (field.getValue().isTextual() && field.getValue().asText().isBlank()) {
                throw invalid(field.getKey() + " is blank");
            }
        }
        return (ObjectNode) given;
    }

    /**
     * 화면이 준 인자를 그 도구의 입력 schema 로 잰다 — 밝힌 칸만, 꼭 있어야 하는 칸이 있고, 값의 JSON 꼴(type·enum·최소·최대·길이·
     * items·properties)이 맞아야 한다. 받은 값은 준 그대로 간다. 결과를 가리키는 도구는 {@link #NODE}·{@link #TABLE} 을 그대로 두고
     * 서버의 좌표는 받지 않는다.
     *
     * @throws SessionService.Rejected {@code request.invalid} — 까닭 한 줄
     */
    static Map<String, Object> arguments(McpToolSpec spec, JsonNode given) {
        ObjectNode args = envelope(given);
        Map<String, Object> schema = spec.inputSchema();
        Map<String, Object> properties = map(schema.get("properties"));
        boolean onResult = onResult(spec);
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> field : (Iterable<Map.Entry<String, JsonNode>>) args::fields) {
            String name = field.getKey();
            JsonNode value = field.getValue();
            if (onResult && (WORKFLOW_ID.equals(name) || INDEX.equals(name))) {
                throw invalid(name + " is not the screen's to give: point at the result with " + NODE + " and " + TABLE);
            }
            if (onResult && NODE.equals(name)) {
                if (!value.isTextual()) {
                    throw invalid(NODE + " is a non-blank string");
                }
            } else if (onResult && TABLE.equals(name)) {
                if (!value.isIntegralNumber() || !value.canConvertToInt() || value.intValue() < 0) {
                    throw invalid(TABLE + " is a whole number of zero or more");
                }
            } else if (!properties.containsKey(name)) {
                throw invalid("unknown argument " + name + " for " + spec.name());
            } else {
                String problem = check(map(properties.get(name)), value, name);
                if (problem != null) {
                    throw invalid(problem);
                }
            }
            out.put(name, JsonMappers.DEFAULT.convertValue(value, Object.class));
        }
        List<String> missing = new ArrayList<>();
        for (Object required : list(schema.get("required"))) {
            String name = String.valueOf(required);
            if (onResult && (WORKFLOW_ID.equals(name) || INDEX.equals(name))) {
                continue;
            }
            if (!out.containsKey(name)) {
                missing.add(name);
            }
        }
        if (onResult && (out.containsKey(NODE) != out.containsKey(TABLE)
                || !out.containsKey(NODE) && requiresResult(schema))) {
            missing.add(NODE + " and " + TABLE);
        }
        if (!missing.isEmpty()) {
            throw invalid(String.join(", ", missing.stream().sorted().toList()) + " is required");
        }
        return out;
    }

    private static boolean requiresResult(Map<String, Object> schema) {
        List<Object> required = list(schema.get("required"));
        return required.contains(WORKFLOW_ID) || required.contains(INDEX);
    }

    /**
     * 쿼리로 온 인자({@code GET}) — 칸의 schema 가 밝힌 꼴로 읽는다: 배열 칸은 되풀이한 값을 모두, 정수·수·참거짓 칸은 그 글을 그 꼴로,
     * 나머지는 글 하나다. 빈 값은 없는 것이다. 읽은 뒤 {@link #arguments} 와 같이 잰다.
     */
    static Map<String, Object> queryArguments(McpToolSpec spec, Map<String, List<String>> query) {
        Map<String, Object> properties = map(spec.inputSchema().get("properties"));
        boolean onResult = onResult(spec);
        ObjectNode args = JsonNodeFactory.instance.objectNode();
        for (Map.Entry<String, List<String>> param : query.entrySet()) {
            String name = param.getKey();
            List<String> values = param.getValue() == null ? List.of() : param.getValue().stream()
                    .filter(v -> v != null && !v.isBlank()).map(String::strip).toList();
            if (values.isEmpty()) {
                continue;
            }
            Map<String, Object> property = map(properties.get(name));
            String type = onResult && TABLE.equals(name) ? "integer" : onResult && NODE.equals(name) ? "string"
                    : typeOf(property);
            if ("array".equals(type)) {
                ArrayNode items = args.putArray(name);
                String itemType = typeOf(map(property.get("items")));
                for (String v : values) {
                    items.add(scalar(name, itemType, v));
                }
            } else if (values.size() > 1) {
                throw invalid(name + " is given once");
            } else {
                args.set(name, scalar(name, type, values.get(0)));
            }
        }
        return arguments(spec, args);
    }

    private static JsonNode scalar(String name, String type, String value) {
        JsonNodeFactory nodes = JsonNodeFactory.instance;
        try {
            return switch (type == null ? "string" : type) {
                case "integer" -> nodes.numberNode(Long.parseLong(value));
                case "number" -> nodes.numberNode(new BigDecimal(value));
                case "boolean" -> {
                    if (!"true".equals(value) && !"false".equals(value)) {
                        throw invalid(name + " is true or false");
                    }
                    yield nodes.booleanNode(Boolean.parseBoolean(value));
                }
                default -> nodes.textNode(value);
            };
        } catch (NumberFormatException e) {
            throw invalid(name + " is a " + ("integer".equals(type) ? "whole number" : "number"));
        }
    }

    // 맨 첫 type 하나 — 여럿이면 null 이 아닌 첫 것. 밝히지 않았으면 null.
    private static String typeOf(Map<String, Object> schema) {
        Object type = schema.get("type");
        if (type instanceof String s) {
            return s;
        }
        for (Object t : list(type)) {
            if (!"null".equals(t)) {
                return String.valueOf(t);
            }
        }
        return null;
    }

    /** @return 맞으면 null, 아니면 까닭 한 줄 */
    private static String check(Map<String, Object> schema, JsonNode value, String path) {
        Object type = schema.get("type");
        List<Object> types = type instanceof String s ? List.of(s) : list(type);
        if (!types.isEmpty() && types.stream().noneMatch(t -> is(String.valueOf(t), value))) {
            return path + " is " + (types.size() == 1 ? article(String.valueOf(types.get(0)))
                    : "one of " + types);
        }
        List<Object> allowed = list(schema.get("enum"));
        if (!allowed.isEmpty() && allowed.stream().noneMatch(a -> JsonMappers.DEFAULT.valueToTree(a).equals(value)
                || a instanceof Number n && value.isNumber() && n.doubleValue() == value.doubleValue())) {
            return path + " is one of " + allowed;
        }
        if (value.isNumber()) {
            if (schema.get("minimum") instanceof Number min && value.doubleValue() < min.doubleValue()) {
                return path + " is at least " + min;
            }
            if (schema.get("maximum") instanceof Number max && value.doubleValue() > max.doubleValue()) {
                return path + " is at most " + max;
            }
        }
        if (value.isTextual()) {
            int length = value.asText().codePointCount(0, value.asText().length());
            if (schema.get("minLength") instanceof Number min && length < min.intValue()) {
                return path + " has at least " + min + " characters";
            }
            if (schema.get("maxLength") instanceof Number max && length > max.intValue()) {
                return path + " has at most " + max + " characters";
            }
        }
        if (value.isArray()) {
            if (schema.get("minItems") instanceof Number min && value.size() < min.intValue()) {
                return path + " has at least " + min + " items";
            }
            if (schema.get("maxItems") instanceof Number max && value.size() > max.intValue()) {
                return path + " has at most " + max + " items";
            }
            Map<String, Object> items = map(schema.get("items"));
            for (int i = 0; i < value.size(); i++) {
                String problem = check(items, value.get(i), path + "[" + i + "]");
                if (problem != null) {
                    return problem;
                }
            }
        }
        if (value.isObject()) {
            return checkObject(schema, value, path);
        }
        return null;
    }

    // 안쪽 객체는 JSON Schema 대로다 — additionalProperties 가 false 일 때만 밝히지 않은 칸을 막는다(맨 위는 늘 막는다).
    private static String checkObject(Map<String, Object> schema, JsonNode value, String path) {
        Map<String, Object> properties = map(schema.get("properties"));
        Object additional = schema.get("additionalProperties");
        for (Map.Entry<String, JsonNode> field : (Iterable<Map.Entry<String, JsonNode>>) value::fields) {
            String at = path + "." + field.getKey();
            String problem = null;
            if (properties.containsKey(field.getKey())) {
                problem = check(map(properties.get(field.getKey())), field.getValue(), at);
            } else if (additional instanceof Map<?, ?>) {
                problem = check(map(additional), field.getValue(), at);
            } else if (Boolean.FALSE.equals(additional)) {
                problem = "unknown field " + at;
            }
            if (problem != null) {
                return problem;
            }
        }
        for (Object required : list(schema.get("required"))) {
            if (!value.has(String.valueOf(required))) {
                return path + "." + required + " is required";
            }
        }
        return null;
    }

    private static boolean is(String type, JsonNode value) {
        return switch (type) {
            case "string" -> value.isTextual();
            case "integer" -> value.isIntegralNumber();
            case "number" -> value.isNumber();
            case "boolean" -> value.isBoolean();
            case "array" -> value.isArray();
            case "object" -> value.isObject();
            case "null" -> value.isNull();
            default -> true;
        };
    }

    private static String article(String type) {
        return switch (type) {
            case "integer" -> "a whole number";
            case "array" -> "an array";
            case "object" -> "an object";
            case "boolean" -> "true or false";
            case "null" -> "null";
            default -> "a " + type;
        };
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Object value) {
        return value instanceof Map<?, ?> m ? (Map<String, Object>) m : Map.of();
    }

    @SuppressWarnings("unchecked")
    private static List<Object> list(Object value) {
        return value instanceof List<?> l ? (List<Object>) l : List.of();
    }

    private static SessionService.Rejected invalid(String problem) {
        return new SessionService.Rejected("request.invalid", problem);
    }
}
