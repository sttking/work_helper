package com.daquv.quviagent.scim;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * SCIM 의 속성 경로 하나(RFC 7644 의 PATCH {@code path} 와 같은 꼴) — {@code attr}, {@code attr.sub}, {@code attr[f eq "v"]},
 * {@code attr[f eq "v"].sub}, 앞에 스키마 URN 이 붙을 수 있다. 거르개는 {@code eq} 하나뿐이다.
 *
 * <p>속성 이름은 대소문자를 가리지 않는다(RFC 7643) — 읽기와 쓰기 모두 있는 칸의 표기를 따른다.
 *
 * @param schema      확장 스키마의 URN — 핵심 스키마(User·Group)면 null 이고 자원 자신이 그릇이다
 * @param filterAttr  거르개의 속성 — 없으면 null
 * @param filterValue 거르개가 견주는 값 — 글·수·참거짓
 */
record ScimPath(String schema, String attr, String filterAttr, JsonNode filterValue, String sub) {

    static final String CORE_USER = "urn:ietf:params:scim:schemas:core:2.0:User";
    static final String CORE_GROUP = "urn:ietf:params:scim:schemas:core:2.0:Group";
    static final String ENTERPRISE_USER = "urn:ietf:params:scim:schemas:extension:enterprise:2.0:User";

    private static final Pattern NAME = Pattern.compile("[A-Za-z$][A-Za-z0-9_$-]*");

    /** @throws ScimError invalidPath */
    static ScimPath parse(String path) {
        if (path == null || path.isBlank()) {
            throw ScimError.invalidPath("a path is required");
        }
        String s = path.strip();
        String schema = null;
        if (s.regionMatches(true, 0, "urn:", 0, 4)) {
            int bracket = s.indexOf('[');
            int cut = (bracket < 0 ? s : s.substring(0, bracket)).lastIndexOf(':');
            schema = s.substring(0, cut);
            s = s.substring(cut + 1);
            if (schema.equalsIgnoreCase(CORE_USER) || schema.equalsIgnoreCase(CORE_GROUP)) {
                schema = null;
            }
        }
        String attr;
        String filterAttr = null;
        JsonNode filterValue = null;
        String sub = null;
        int bracket = s.indexOf('[');
        if (bracket >= 0) {
            int close = s.lastIndexOf(']');
            if (close < bracket) {
                throw ScimError.invalidPath("a filter in a path is closed with ]");
            }
            attr = s.substring(0, bracket);
            String[] filter = ScimFilter.eq(s.substring(bracket + 1, close));
            filterAttr = filter[0];
            filterValue = ScimFilter.literal(filter[1]);
            String rest = s.substring(close + 1);
            if (!rest.isEmpty()) {
                if (!rest.startsWith(".")) {
                    throw ScimError.invalidPath("a filter in a path is followed only by .subAttribute");
                }
                sub = rest.substring(1);
            }
        } else {
            int dot = s.indexOf('.');
            attr = dot < 0 ? s : s.substring(0, dot);
            sub = dot < 0 ? null : s.substring(dot + 1);
        }
        if (!NAME.matcher(attr).matches() || sub != null && !NAME.matcher(sub).matches()
                || filterAttr != null && !NAME.matcher(filterAttr).matches()) {
            throw ScimError.invalidPath("a path names attributes with letters, digits, _ and -");
        }
        return new ScimPath(schema, attr, filterAttr, filterValue, sub);
    }

    static boolean valid(String path) {
        try {
            parse(path);
            return true;
        } catch (ScimError e) {
            return false;
        }
    }

    /** 이 경로가 가리키는 값 — 없으면 null. 거르개가 있으면 맞은 원소(또는 그 하위 속성)의 배열이다. */
    JsonNode read(ObjectNode resource) {
        ObjectNode container = container(resource, false);
        if (container == null) {
            return null;
        }
        JsonNode current = field(container, attr);
        if (current == null || current.isNull()) {
            return null;
        }
        if (filterAttr == null) {
            return sub == null ? current : current.isObject() ? field((ObjectNode) current, sub) : null;
        }
        if (!current.isArray()) {
            return null;
        }
        ArrayNode out = JsonNodeFactory.instance.arrayNode();
        for (JsonNode element : matching((ArrayNode) current)) {
            JsonNode picked = sub == null ? element : element.isObject() ? field((ObjectNode) element, sub) : null;
            if (picked != null && !picked.isNull()) {
                out.add(picked);
            }
        }
        return out.isEmpty() ? null : out;
    }

    /** 확장 스키마면 그 스키마의 그릇 — 없으면 {@code create} 일 때 만든다. */
    ObjectNode container(ObjectNode resource, boolean create) {
        if (schema == null) {
            return resource;
        }
        String key = key(resource, schema);
        JsonNode found = resource.get(key);
        if (found instanceof ObjectNode o) {
            return o;
        }
        if (!create) {
            return null;
        }
        return resource.putObject(key);
    }

    /** 거르개에 맞는 원소 — 글은 대소문자를 가리지 않고 견준다. */
    List<ObjectNode> matching(ArrayNode array) {
        List<ObjectNode> out = new ArrayList<>();
        for (JsonNode element : array) {
            if (element instanceof ObjectNode o) {
                JsonNode v = field(o, filterAttr);
                if (v != null && same(v, filterValue)) {
                    out.add(o);
                }
            }
        }
        return out;
    }

    static boolean same(JsonNode a, JsonNode b) {
        if (a.isTextual() && b.isTextual()) {
            return a.asText().equalsIgnoreCase(b.asText());
        }
        return a.isValueNode() && b.isValueNode() ? a.asText().equalsIgnoreCase(b.asText()) : a.equals(b);
    }

    /** 이름이 대소문자만 다른 칸의 값. */
    static JsonNode field(ObjectNode node, String name) {
        return node.get(key(node, name));
    }

    /** 대소문자만 다른 칸이 있으면 그 표기, 없으면 주어진 이름. */
    static String key(ObjectNode node, String name) {
        if (node.has(name)) {
            return name;
        }
        Iterator<Map.Entry<String, JsonNode>> fields = node.fields();
        while (fields.hasNext()) {
            String k = fields.next().getKey();
            if (k.equalsIgnoreCase(name)) {
                return k;
            }
        }
        return name;
    }
}
