package com.daquv.quviagent.scim;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quviagent.account.CustomRoles;
import com.daquv.quviagent.account.ProvisionedPeople;
import com.daquv.quviagent.group.IdpGroups;
import com.daquv.quviagent.group.IdpMappings;
import com.daquv.quviagent.group.KeptAttributes;
import com.daquv.quviagent.store.LongTexts;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * SCIM 의 User — 계정 하나. {@code id}·{@code userName} 은 계정의 id 이고, {@code displayName}·{@code name} 이 계정의 이름, {@code active}
 * 가 해지되지 않았는가다. 배포가 매핑한 속성은 지닌 Request Attribute 가 된다.
 *
 * <p>IdP 가 보낸 마지막 모양(비밀번호는 빼고)을 사람마다 하나 둔다 — PATCH 를 얹을 바탕이고, IdP 가 다시 읽을 때 보낸 그대로를 돌려주는 자리다.
 * 토큰에는 매핑한 것만 실린다. 계정을 지우면 함께 지운다({@link ScimAccountDeletions}).
 */
@Service
class ScimUsers {

    static final String TEXT_TYPE = "scimUser";
    private static final String FIELD = "resource";
    private static final int MAX_EXTERNAL_ID = 255;
    /** IdP 가 보내도 두지 않는 칸 — 비밀번호는 받지도 돌려주지도 않고, 나머지는 quring 이 그 자리에서 채운다. */
    private static final Set<String> NOT_KEPT = Set.of("password", "id", "meta", "groups");

    private final ProvisionedPeople people;
    private final QuringScimUserRepository externalIds;
    private final LongTexts texts;
    private final IdpMappings mappings;
    private final KeptAttributes attributes;
    private final IdpGroups groups;
    private final TransactionTemplate tx;

    ScimUsers(ProvisionedPeople people, QuringScimUserRepository externalIds, LongTexts texts, IdpMappings mappings,
              KeptAttributes attributes, IdpGroups groups, PlatformTransactionManager txm) {
        this.people = people;
        this.externalIds = externalIds;
        this.texts = texts;
        this.mappings = mappings;
        this.attributes = attributes;
        this.groups = groups;
        this.tx = new TransactionTemplate(txm);
    }

    /** IdP 가 준 것 가운데 계정에 서는 것. */
    private record Given(String userName, String name, boolean active, String externalId, ObjectNode kept) {
    }

    // ===== 읽기 =====

    ObjectNode get(String id, String base) {
        ProvisionedPeople.Person p = people.find(id).orElseThrow(() -> ScimError.notFound("User"));
        return render(p, base);
    }

    ObjectNode list(ScimFilter filter, int startIndex, int count, String base) {
        List<ProvisionedPeople.Person> found;
        if (filter == null) {
            found = people.all();
        } else {
            found = switch (filter.attribute()) {
                case "username" -> people.findIgnoringCase(filter.value()).stream().toList();
                case "externalid" -> filter.value() == null ? List.of()
                        : externalIds.findByExternalId(filter.value()).stream()
                                .flatMap(u -> people.find(u.getUserId()).stream()).toList();
                default -> people.all().stream()
                        .filter(p -> filter.value() != null && filter.value().equalsIgnoreCase(p.name())).toList();
            };
        }
        return ScimJson.list(found, startIndex, count, p -> render(p, base));
    }

    /** 해지되지 않은 계정인가 — 없는 계정이면 null. */
    Boolean active(String id) {
        return people.find(id).map(ProvisionedPeople.Person::active).orElse(null);
    }

    // ===== 쓰기 =====

    ObjectNode create(JsonNode body, String base) {
        Given g = given(body);
        ProvisionedPeople.Person made;
        try {
            made = people.create(g.userName(), g.name(), g.active());
        } catch (CustomRoles.Rejected e) {
            throw refused(e);
        }
        keep(made.id(), g);
        return render(made, base);
    }

    ObjectNode replace(String id, JsonNode body, String base) {
        ProvisionedPeople.Person p = people.find(id).orElseThrow(() -> ScimError.notFound("User"));
        return write(p, given(body), base);
    }

    ObjectNode patch(String id, JsonNode body, String base) {
        ProvisionedPeople.Person p = people.find(id).orElseThrow(() -> ScimError.notFound("User"));
        ObjectNode resource = resource(p);
        ScimPatch.apply(resource, body);
        return write(p, given(resource), base);
    }

    void delete(String id) {
        people.find(id).orElseThrow(() -> ScimError.notFound("User"));
        try {
            people.delete(ScimController.ACTOR, id);
        } catch (CustomRoles.Rejected e) {
            throw refused(e);
        }
    }

    private ObjectNode write(ProvisionedPeople.Person p, Given g, String base) {
        if (!g.userName().equalsIgnoreCase(p.id())) {
            throw ScimError.mutability("userName is the account's id and does not change");
        }
        try {
            // 멈춤이 거절되면 아무것도 바뀌지 않게 먼저 한다.
            people.setActive(p.id(), g.active());
            if (g.name() != null) {
                people.rename(p.id(), g.name());
            }
        } catch (CustomRoles.Rejected e) {
            throw refused(e);
        }
        keep(p.id(), g);
        return render(people.find(p.id()).orElseThrow(), base);
    }

    private void keep(String userId, Given g) {
        tx.executeWithoutResult(s -> {
            externalIds.save(new QuringScimUser(userId, g.externalId(), LocalDateTime.now(ZoneOffset.UTC)));
            texts.write(TEXT_TYPE, userId, FIELD, g.kept().toString());
        });
        attributes.replaceFromIdp(userId, mapped(g.kept()), mappings.names(IdpMappings.Source.CLAIM));
    }

    // ===== 모양 =====

    /** PATCH 를 얹을 바탕 — IdP 가 보낸 마지막 모양 위에 계정이 지금 쥔 것. */
    private ObjectNode resource(ProvisionedPeople.Person p) {
        ObjectNode r = stored(p.id());
        if (r == null) {
            r = JsonMappers.DEFAULT.createObjectNode();
            r.put("displayName", p.name());
            r.putObject("name").put("formatted", p.name());
        } else if (r.has(ScimPath.key(r, "displayName"))) {
            r.put(ScimPath.key(r, "displayName"), p.name());
        }
        r.put(ScimPath.key(r, "userName"), p.id());
        r.put(ScimPath.key(r, "active"), p.active());
        String externalId = externalIds.findById(p.id()).map(QuringScimUser::getExternalId).orElse(null);
        if (externalId != null) {
            r.put(ScimPath.key(r, "externalId"), externalId);
        } else {
            r.remove(ScimPath.key(r, "externalId"));
        }
        return r;
    }

    private ObjectNode render(ProvisionedPeople.Person p, String base) {
        ObjectNode body = resource(p);
        ObjectNode out = JsonMappers.DEFAULT.createObjectNode();
        ArrayNode schemas = out.putArray("schemas").add(ScimPath.CORE_USER);
        if (body.has(ScimPath.key(body, ScimPath.ENTERPRISE_USER))) {
            schemas.add(ScimPath.ENTERPRISE_USER);
        }
        out.put("id", p.id());
        body.remove(ScimPath.key(body, "schemas"));
        out.setAll(body);
        ArrayNode memberOf = out.putArray("groups");
        groups.of(p.id()).forEach(g -> memberOf.addObject().put("value", String.valueOf(g.id())).put("display",
                g.name()).put("type", "direct"));
        out.putObject("meta").put("resourceType", "User").put("location", base + "/Users/" + p.id());
        return out;
    }

    private ObjectNode stored(String userId) {
        String text = texts.read(TEXT_TYPE, userId, FIELD);
        if (text == null) {
            return null;
        }
        try {
            JsonNode node = JsonMappers.DEFAULT.readTree(text);
            return node instanceof ObjectNode o ? o : null;
        } catch (IOException e) {
            return null;
        }
    }

    // ===== 읽어 들이기 =====

    private static Given given(JsonNode body) {
        ObjectNode r = asObject(body);
        JsonNode userName = ScimPath.field(r, "userName");
        if (userName == null || !userName.isTextual() || userName.asText().isBlank()) {
            throw ScimError.invalidValue("userName is required");
        }
        JsonNode externalId = ScimPath.field(r, "externalId");
        String external = externalId == null || externalId.isNull() || externalId.asText().isBlank() ? null
                : externalId.asText().strip();
        if (external != null && external.length() > MAX_EXTERNAL_ID) {
            throw ScimError.invalidValue("externalId is at most " + MAX_EXTERNAL_ID + " characters");
        }
        JsonNode active = ScimPath.field(r, "active");
        boolean isActive = active == null || active.isNull() || activeOf(active);
        ObjectNode kept = r.deepCopy();
        List<String> drop = new ArrayList<>();
        kept.fieldNames().forEachRemaining(k -> {
            if (NOT_KEPT.stream().anyMatch(k::equalsIgnoreCase)) {
                drop.add(k);
            }
        });
        kept.remove(drop);
        return new Given(userName.asText().strip(), nameOf(r), isActive, external, kept);
    }

    // displayName, 없으면 name.formatted, 없으면 givenName familyName — 어느 것도 없으면 이름을 바꾸지 않는다.
    private static String nameOf(ObjectNode r) {
        JsonNode display = ScimPath.field(r, "displayName");
        if (display != null && display.isTextual() && !display.asText().isBlank()) {
            return display.asText();
        }
        JsonNode name = ScimPath.field(r, "name");
        if (name instanceof ObjectNode n) {
            JsonNode formatted = ScimPath.field(n, "formatted");
            if (formatted != null && formatted.isTextual() && !formatted.asText().isBlank()) {
                return formatted.asText();
            }
            String given = text(ScimPath.field(n, "givenName"));
            String family = text(ScimPath.field(n, "familyName"));
            String joined = (given + " " + family).strip();
            if (!joined.isEmpty()) {
                return joined;
            }
        }
        return null;
    }

    // Entra 는 active 를 "True"·"False" 글로 보낸다.
    static boolean activeOf(JsonNode active) {
        if (active.isBoolean()) {
            return active.booleanValue();
        }
        if (active.isTextual() && ("true".equalsIgnoreCase(active.asText().strip())
                || "false".equalsIgnoreCase(active.asText().strip()))) {
            return "true".equalsIgnoreCase(active.asText().strip());
        }
        throw ScimError.invalidValue("active is true or false");
    }

    private static ObjectNode asObject(JsonNode body) {
        if (!(body instanceof ObjectNode o)) {
            throw ScimError.invalidSyntax("a User is a JSON object");
        }
        return o;
    }

    private static String text(JsonNode node) {
        return node != null && node.isValueNode() && !node.isNull() ? node.asText().strip() : "";
    }

    // ===== 매핑 =====

    private Map<String, Object> mapped(ObjectNode resource) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (IdpMappings.Line line : mappings.lines(IdpMappings.Source.SCIM)) {
            ScimPath path;
            try {
                path = ScimPath.parse(line.from());
            } catch (ScimError e) {
                continue;
            }
            Object value = value(path.read(resource), path.filterAttr() != null);
            if (value != null) {
                out.put(line.name(), value);
            }
        }
        return out;
    }

    // 글 하나, 또는 글의 목록 — 복합 값은 그 value 를 읽는다. 거르개로 고른 원소가 하나면 글 하나다.
    private static Object value(JsonNode node, boolean filtered) {
        if (node == null || node.isNull()) {
            return null;
        }
        if (node.isValueNode()) {
            return node.asText();
        }
        if (node.isArray()) {
            List<String> out = new ArrayList<>();
            Iterator<JsonNode> it = node.elements();
            while (it.hasNext()) {
                JsonNode e = it.next();
                JsonNode v = e instanceof ObjectNode o ? ScimPath.field(o, "value") : e;
                if (v != null && v.isValueNode() && !v.isNull()) {
                    out.add(v.asText());
                }
            }
            if (out.isEmpty()) {
                return null;
            }
            return filtered && out.size() == 1 ? out.get(0) : out;
        }
        JsonNode v = ScimPath.field((ObjectNode) node, "value");
        return v != null && v.isValueNode() && !v.isNull() ? v.asText() : node;
    }

    // ===== 거절 =====

    private static ScimError refused(CustomRoles.Rejected e) {
        return switch (e.code()) {
            case "account.idTaken" -> ScimError.uniqueness("idTaken", "a User with that userName exists");
            case "account.tombstone" -> ScimError.uniqueness("tombstone",
                    "that userName belonged to a deleted account and is never given again");
            case "account.restoresOthers" -> new ScimError(403, null, "restoresOthers", e.getMessage());
            case "account.lastAccessAdmin" -> new ScimError(409, null, "lastAccessAdmin", e.getMessage());
            case "account.notFound" -> ScimError.notFound("User");
            default -> ScimError.invalidValue(e.getMessage());
        };
    }
}
