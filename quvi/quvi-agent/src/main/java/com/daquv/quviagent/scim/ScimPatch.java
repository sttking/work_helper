package com.daquv.quviagent.scim;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * SCIM PATCH(RFC 7644) 를 자원의 JSON 에 얹는다 — {@code add}·{@code replace}·{@code remove}(대소문자 무시), {@code path} 가 있는 꼴과
 * 없는 꼴(값이 속성 → 값의 객체, 그 열쇠가 {@code name.givenName} 이나 스키마 URN 이어도) 모두.
 *
 * <p>함정: 복합 속성을 바꾸면 준 하위 속성만 바뀐다(RFC 의 replace). 여러 값 속성은 add 가 덧붙이고 replace 가 통째로 간다. 여러 값
 * 속성에서 {@code remove} 에 값이 실리면 그 값의 원소만 뺀다(Entra 가 구성원을 그렇게 뺀다).
 */
final class ScimPatch {

    static final String SCHEMA = "urn:ietf:params:scim:api:messages:2.0:PatchOp";
    private static final Set<String> RESOURCES = Set.of("user", "group");

    private enum Op { ADD, REPLACE, REMOVE }

    private ScimPatch() {
    }

    /** @throws ScimError invalidSyntax·invalidPath·invalidValue·noTarget — 그때 {@code resource} 는 반쯤 바뀌었을 수 있다 */
    static void apply(ObjectNode resource, JsonNode body) {
        JsonNode operations = body == null || !body.isObject() ? null : ScimPath.field((ObjectNode) body, "Operations");
        if (operations == null || !operations.isArray() || operations.isEmpty()) {
            throw ScimError.invalidSyntax("a PatchOp carries Operations");
        }
        for (JsonNode operation : operations) {
            if (!operation.isObject()) {
                throw ScimError.invalidSyntax("an operation is an object");
            }
            ObjectNode o = (ObjectNode) operation;
            Op op = op(ScimPath.field(o, "op"));
            JsonNode pathNode = ScimPath.field(o, "path");
            JsonNode value = ScimPath.field(o, "value");
            if (pathNode == null || pathNode.isNull() || pathNode.asText().isBlank()) {
                if (op == Op.REMOVE) {
                    throw new ScimError(400, "noTarget", "noTarget", "remove names a path");
                }
                if (value == null || !value.isObject()) {
                    throw ScimError.invalidValue("an operation with no path carries an object of attributes");
                }
                Iterator<Map.Entry<String, JsonNode>> fields = value.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> f = fields.next();
                    String key = f.getKey();
                    if (isSchema(key) && f.getValue().isObject()) {
                        Iterator<Map.Entry<String, JsonNode>> inner = f.getValue().fields();
                        while (inner.hasNext()) {
                            Map.Entry<String, JsonNode> g = inner.next();
                            at(resource, op, ScimPath.parse(key + ":" + g.getKey()), g.getValue());
                        }
                    } else {
                        at(resource, op, ScimPath.parse(key), f.getValue());
                    }
                }
            } else {
                at(resource, op, ScimPath.parse(pathNode.asText()), value);
            }
        }
    }

    // 값의 열쇠가 스키마 URN 자체인가 — 끝 조각이 자원의 이름(User·Group)이다.
    private static boolean isSchema(String key) {
        if (!key.regionMatches(true, 0, "urn:", 0, 4)) {
            return false;
        }
        return RESOURCES.contains(key.substring(key.lastIndexOf(':') + 1).toLowerCase(Locale.ROOT));
    }

    private static Op op(JsonNode node) {
        String name = node == null ? "" : node.asText().strip().toUpperCase(Locale.ROOT);
        try {
            return Op.valueOf(name);
        } catch (IllegalArgumentException e) {
            throw ScimError.invalidSyntax("op is add, replace or remove");
        }
    }

    private static void at(ObjectNode resource, Op op, ScimPath p, JsonNode value) {
        if (op != Op.REMOVE && (value == null || value.isNull())) {
            // 값이 null 인 add·replace 는 그 속성을 비우는 것과 같다.
            at(resource, Op.REMOVE, p, null);
            return;
        }
        ObjectNode container = p.container(resource, op != Op.REMOVE);
        if (container == null) {
            return;
        }
        String key = ScimPath.key(container, p.attr());
        JsonNode current = container.get(key);
        if (op == Op.REMOVE) {
            remove(container, key, current, p, value);
            return;
        }
        if (p.filterAttr() == null && p.sub() == null) {
            if (op == Op.ADD && current instanceof ArrayNode array) {
                if (value.isArray()) {
                    value.forEach(v -> addOnce(array, v));
                } else {
                    addOnce(array, value);
                }
            } else if (current instanceof ObjectNode object && value.isObject()) {
                merge(object, (ObjectNode) value);
            } else {
                container.set(key, value.deepCopy());
            }
            return;
        }
        if (p.filterAttr() == null) {
            ObjectNode object = current instanceof ObjectNode o ? o : container.putObject(key);
            object.set(ScimPath.key(object, p.sub()), value.deepCopy());
            return;
        }
        ArrayNode array = current instanceof ArrayNode a ? a : container.putArray(key);
        List<ObjectNode> matched = p.matching(array);
        if (matched.isEmpty()) {
            ObjectNode element = array.addObject();
            element.set(p.filterAttr(), p.filterValue().deepCopy());
            if (p.sub() != null) {
                element.set(p.sub(), value.deepCopy());
            } else if (value.isObject()) {
                merge(element, (ObjectNode) value);
            }
            return;
        }
        for (ObjectNode element : matched) {
            if (p.sub() != null) {
                element.set(ScimPath.key(element, p.sub()), value.deepCopy());
            } else if (value.isObject()) {
                merge(element, (ObjectNode) value);
            } else {
                throw ScimError.invalidValue("a filtered path without a sub-attribute takes an object");
            }
        }
    }

    private static void remove(ObjectNode container, String key, JsonNode current, ScimPath p, JsonNode value) {
        if (current == null) {
            return;
        }
        if (p.filterAttr() == null && p.sub() == null) {
            if (current instanceof ArrayNode array && value != null && !value.isNull()) {
                List<JsonNode> gone = new ArrayList<>();
                if (value.isArray()) {
                    value.forEach(gone::add);
                } else {
                    gone.add(value);
                }
                for (int i = array.size() - 1; i >= 0; i--) {
                    JsonNode element = array.get(i);
                    if (gone.stream().anyMatch(g -> sameElement(element, g))) {
                        array.remove(i);
                    }
                }
            } else {
                container.remove(key);
            }
            return;
        }
        if (p.filterAttr() == null) {
            if (current instanceof ObjectNode object) {
                object.remove(ScimPath.key(object, p.sub()));
            }
            return;
        }
        if (!(current instanceof ArrayNode array)) {
            return;
        }
        List<ObjectNode> matched = p.matching(array);
        if (p.sub() != null) {
            matched.forEach(m -> m.remove(ScimPath.key(m, p.sub())));
            return;
        }
        for (int i = array.size() - 1; i >= 0; i--) {
            JsonNode element = array.get(i);
            if (matched.stream().anyMatch(m -> m == element)) {
                array.remove(i);
            }
        }
    }

    private static void addOnce(ArrayNode array, JsonNode value) {
        for (JsonNode element : array) {
            if (sameElement(element, value)) {
                if (element instanceof ObjectNode o && value.isObject()) {
                    merge(o, (ObjectNode) value);
                }
                return;
            }
        }
        array.add(value.deepCopy());
    }

    // 여러 값 속성의 원소는 그 value 로 같은지 본다 — value 가 없으면 모양 전체로.
    private static boolean sameElement(JsonNode a, JsonNode b) {
        JsonNode av = a instanceof ObjectNode o ? ScimPath.field(o, "value") : a;
        JsonNode bv = b instanceof ObjectNode o ? ScimPath.field(o, "value") : b;
        if (av != null && bv != null && av.isValueNode() && bv.isValueNode()) {
            return av.asText().equals(bv.asText());
        }
        return a.equals(b);
    }

    private static void merge(ObjectNode into, ObjectNode from) {
        Iterator<Map.Entry<String, JsonNode>> fields = from.fields();
        while (fields.hasNext()) {
            Map.Entry<String, JsonNode> f = fields.next();
            into.set(ScimPath.key(into, f.getKey()), f.getValue().deepCopy());
        }
    }
}
