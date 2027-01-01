package com.daquv.quviagent.scim;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.daquv.quviagent.group.GroupRejected;
import com.daquv.quviagent.group.IdpGroups;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * SCIM 의 Group — IdP group 하나. {@code id} 는 quring 의 Group id, {@code displayName} 이 이름, {@code members[].value} 가 계정 id
 * 다. IdP 가 부르는 값은 {@code externalId}, 없으면 {@code displayName} 이다 — 그래서 {@code externalId} 를 받지 않은 Group 은 이름을
 * 바꾸면 그 값도 따라간다.
 *
 * <p>불변식: quring group 은 SCIM 에 없는 것과 같다 — 읽으면 404, 바꾸려 하면 거절이다. 닿는 Universe·좁히는 것은 SCIM 이 건드리지
 * 않는다.
 */
@Service
class ScimGroups {

    private final IdpGroups groups;

    ScimGroups(IdpGroups groups) {
        this.groups = groups;
    }

    private record Given(String name, String externalId, List<String> members) {
    }

    ObjectNode get(String id, String base, boolean withMembers) {
        return render(find(id), base, withMembers);
    }

    ObjectNode list(ScimFilter filter, int startIndex, int count, String base, boolean withMembers) {
        List<IdpGroups.Pushed> found = groups.all().stream().filter(g -> filter == null || filter.value() != null
                && switch (filter.attribute()) {
                    case "externalid" -> filter.value().equals(g.externalId());
                    default -> filter.value().equalsIgnoreCase(g.name());
                }).toList();
        return ScimJson.list(found, startIndex, count, g -> render(g, base, withMembers));
    }

    ObjectNode create(JsonNode body, String base) {
        Given g = given(body);
        try {
            return render(groups.create(g.name(), g.externalId(), g.members()), base, true);
        } catch (GroupRejected e) {
            throw refused(e);
        }
    }

    ObjectNode replace(String id, JsonNode body, String base) {
        IdpGroups.Pushed current = requireIdp(id);
        return change(current, given(body), base);
    }

    ObjectNode patch(String id, JsonNode body, String base) {
        IdpGroups.Pushed current = requireIdp(id);
        ObjectNode resource = render(current, base, true);
        ScimPatch.apply(resource, body);
        return change(current, given(resource), base);
    }

    void delete(String id) {
        IdpGroups.Pushed current = requireIdp(id);
        try {
            groups.delete(current.id());
        } catch (GroupRejected e) {
            throw refused(e);
        }
    }

    private ObjectNode change(IdpGroups.Pushed current, Given g, String base) {
        try {
            return render(groups.change(current.id(), g.name(), g.externalId(), g.members()), base, true);
        } catch (GroupRejected e) {
            throw refused(e);
        }
    }

    private IdpGroups.Pushed requireIdp(String id) {
        if (groups.isQuringGroup(id)) {
            throw new ScimError(403, null, "quringGroup", "a Group made here changes only here");
        }
        return find(id);
    }

    private IdpGroups.Pushed find(String id) {
        return groups.find(id).orElseThrow(() -> ScimError.notFound("Group"));
    }

    // ===== 모양 =====

    private static ObjectNode render(IdpGroups.Pushed g, String base, boolean withMembers) {
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        out.putArray("schemas").add(ScimPath.CORE_GROUP);
        out.put("id", String.valueOf(g.id()));
        if (g.externalId() != null) {
            out.put("externalId", g.externalId());
        }
        out.put("displayName", g.name());
        if (withMembers) {
            ArrayNode members = out.putArray("members");
            g.members().forEach(m -> members.addObject().put("value", m));
        }
        out.putObject("meta").put("resourceType", "Group").put("created", iso(g.createdAt()))
                .put("lastModified", iso(g.updatedAt())).put("location", base + "/Groups/" + g.id());
        return out;
    }

    private static String iso(LocalDateTime at) {
        return at == null ? null : at.toInstant(ZoneOffset.UTC).toString();
    }

    // ===== 읽어 들이기 =====

    private static Given given(JsonNode body) {
        if (!(body instanceof ObjectNode r)) {
            throw ScimError.invalidSyntax("a Group is a JSON object");
        }
        JsonNode name = ScimPath.field(r, "displayName");
        if (name == null || !name.isTextual() || name.asText().isBlank()) {
            throw ScimError.invalidValue("displayName is required");
        }
        JsonNode externalId = ScimPath.field(r, "externalId");
        String external = externalId != null && externalId.isValueNode() && !externalId.isNull()
                ? externalId.asText() : null;
        List<String> members = new ArrayList<>();
        JsonNode listed = ScimPath.field(r, "members");
        if (listed != null && !listed.isNull()) {
            if (!listed.isArray()) {
                throw ScimError.invalidValue("members is a list");
            }
            for (JsonNode m : listed) {
                JsonNode value = m instanceof ObjectNode o ? ScimPath.field(o, "value") : null;
                if (value == null || !value.isValueNode() || value.asText().isBlank()) {
                    throw ScimError.invalidValue("a member names a User by value");
                }
                members.add(value.asText().strip());
            }
        }
        return new Given(name.asText(), external, members);
    }

    private static ScimError refused(GroupRejected e) {
        return switch (e.code()) {
            case "group.idpKeyTaken" -> ScimError.uniqueness("idpKeyTaken", e.getMessage());
            case "group.notFound" -> ScimError.notFound("Group");
            case "account.notFound" -> ScimError.invalidValue("a member is not a User");
            default -> ScimError.invalidValue(e.getMessage());
        };
    }
}
