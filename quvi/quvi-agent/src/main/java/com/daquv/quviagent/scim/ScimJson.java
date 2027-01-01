package com.daquv.quviagent.scim;

import java.util.List;
import java.util.function.Function;

import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** SCIM 의 고정된 모양 — 목록(ListResponse), 오류(Error), 그리고 문이 무엇을 하는지 알리는 세 자원(RFC 7643 §5–7). */
final class ScimJson {

    static final String LIST = "urn:ietf:params:scim:api:messages:2.0:ListResponse";
    static final String ERROR = "urn:ietf:params:scim:api:messages:2.0:Error";
    static final int DEFAULT_COUNT = 100;
    static final int MAX_COUNT = 200;

    private ScimJson() {
    }

    /**
     * @param startIndex 1 부터 — 그보다 작으면 1 이다
     * @param count      한 쪽의 수 — 음수는 0, {@value #MAX_COUNT} 를 넘으면 그만큼
     */
    static <T> ObjectNode list(List<T> all, int startIndex, int count, Function<T, ObjectNode> render) {
        int start = Math.max(1, startIndex);
        int size = Math.max(0, Math.min(MAX_COUNT, count));
        List<T> page = all.stream().skip(start - 1L).limit(size).toList();
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.putArray("schemas").add(LIST);
        out.put("totalResults", all.size());
        out.put("startIndex", start);
        out.put("itemsPerPage", page.size());
        ArrayNode resources = out.putArray("Resources");
        page.forEach(t -> resources.add(render.apply(t)));
        return out;
    }

    static ObjectNode error(int status, String scimType, String detail) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.putArray("schemas").add(ERROR);
        out.put("status", String.valueOf(status));
        if (scimType != null) {
            out.put("scimType", scimType);
        }
        out.put("detail", detail);
        return out;
    }

    static ObjectNode serviceProviderConfig(String base) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.putArray("schemas").add("urn:ietf:params:scim:schemas:core:2.0:ServiceProviderConfig");
        out.putObject("patch").put("supported", true);
        out.putObject("bulk").put("supported", false).put("maxOperations", 0).put("maxPayloadSize", 0);
        out.putObject("filter").put("supported", true).put("maxResults", MAX_COUNT);
        out.putObject("changePassword").put("supported", false);
        out.putObject("sort").put("supported", false);
        out.putObject("etag").put("supported", false);
        out.putArray("authenticationSchemes").addObject().put("type", "oauthbearertoken").put("name", "OAuth Bearer Token")
                .put("description", "The SCIM token an Access Admin issues here").put("primary", true);
        out.putObject("meta").put("resourceType", "ServiceProviderConfig")
                .put("location", base + "/ServiceProviderConfig");
        return out;
    }

    static List<ObjectNode> resourceTypes(String base) {
        ObjectNode user = resourceType(base, "User", "/Users", ScimPath.CORE_USER);
        user.putArray("schemaExtensions").addObject().put("schema", ScimPath.ENTERPRISE_USER).put("required", false);
        return List.of(user, resourceType(base, "Group", "/Groups", ScimPath.CORE_GROUP));
    }

    private static ObjectNode resourceType(String base, String name, String endpoint, String schema) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.putArray("schemas").add("urn:ietf:params:scim:schemas:core:2.0:ResourceType");
        out.put("id", name).put("name", name).put("endpoint", endpoint).put("schema", schema);
        out.putObject("meta").put("resourceType", "ResourceType").put("location", base + "/ResourceTypes/" + name);
        return out;
    }

    static List<ObjectNode> schemas(String base) {
        ObjectNode user = schema(base, ScimPath.CORE_USER, "User");
        ArrayNode ua = user.putArray("attributes");
        attribute(ua, "userName", "string", false, true, "readWrite", "server");
        ObjectNode name = attribute(ua, "name", "complex", false, false, "readWrite", "none");
        ArrayNode subs = name.putArray("subAttributes");
        for (String sub : List.of("formatted", "familyName", "givenName", "middleName")) {
            attribute(subs, sub, "string", false, false, "readWrite", "none");
        }
        attribute(ua, "displayName", "string", false, false, "readWrite", "none");
        attribute(ua, "active", "boolean", false, false, "readWrite", "none");
        attribute(ua, "externalId", "string", false, false, "readWrite", "none");
        ObjectNode password = attribute(ua, "password", "string", false, false, "writeOnly", "none");
        password.put("returned", "never");
        attribute(ua, "groups", "complex", true, false, "readOnly", "none");

        ObjectNode enterprise = schema(base, ScimPath.ENTERPRISE_USER, "EnterpriseUser");
        ArrayNode ea = enterprise.putArray("attributes");
        for (String attr : List.of("employeeNumber", "costCenter", "organization", "division", "department")) {
            attribute(ea, attr, "string", false, false, "readWrite", "none");
        }
        attribute(ea, "manager", "complex", false, false, "readWrite", "none").putArray("subAttributes")
                .addObject().put("name", "value").put("type", "string").put("multiValued", false)
                .put("required", false).put("mutability", "readWrite").put("returned", "default")
                .put("uniqueness", "none");

        ObjectNode group = schema(base, ScimPath.CORE_GROUP, "Group");
        ArrayNode ga = group.putArray("attributes");
        attribute(ga, "displayName", "string", false, true, "readWrite", "none");
        attribute(ga, "externalId", "string", false, false, "readWrite", "none");
        ObjectNode members = attribute(ga, "members", "complex", true, false, "readWrite", "none");
        members.putArray("subAttributes").addObject().put("name", "value").put("type", "string")
                .put("multiValued", false).put("required", false).put("mutability", "immutable")
                .put("returned", "default").put("uniqueness", "none");
        return List.of(user, enterprise, group);
    }

    private static ObjectNode schema(String base, String id, String name) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.putArray("schemas").add("urn:ietf:params:scim:schemas:core:2.0:Schema");
        out.put("id", id).put("name", name);
        out.putObject("meta").put("resourceType", "Schema").put("location", base + "/Schemas/" + id);
        return out;
    }

    private static ObjectNode attribute(ArrayNode into, String name, String type, boolean multi, boolean required,
                                        String mutability, String uniqueness) {
        return into.addObject().put("name", name).put("type", type).put("multiValued", multi)
                .put("required", required).put("caseExact", false).put("mutability", mutability)
                .put("returned", "default").put("uniqueness", uniqueness);
    }
}
