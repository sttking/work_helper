package com.daquv.quviagent.scim;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Set;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * SCIM 2.0 의 문({@code /scim/v2}) — 고객사 IdP 의 SCIM client 가 사람과 IdP group 을 민다. 배포의 SCIM 토큰을 낸 적이 없으면 문이
 * 없고(404), 다른 bearer 는 401 이다.
 *
 * <p>함정: 제품의 모든 문 가운데 이 문만 PUT·PATCH·DELETE 를 받는다 — IdP 의 SCIM client 는 제품의 것이 아니고 RFC 7644 대로 쓴다.
 * {@code HttpMethodPolicyTest} 가 이 클래스 밖의 그런 매핑을 막는다. 바꾸는 요청은 되든 거절되든 감사 한 줄이다(받은 값은 싣지 않는다).
 */
@RestController
class ScimController {

    static final String BASE = "/scim/v2";
    static final MediaType SCIM = MediaType.parseMediaType("application/scim+json");
    static final String ACTOR = "scim";

    private static final Set<String> USER_FILTERS = Set.of("username", "externalid", "displayname");
    private static final Set<String> GROUP_FILTERS = Set.of("displayname", "externalid");

    private final ScimTokens tokens;
    private final ScimUsers users;
    private final ScimGroups groups;
    private final AuditLog audit;
    private final ObjectProvider<IssuerSettings> issuer;

    ScimController(ScimTokens tokens, ScimUsers users, ScimGroups groups, AuditLog audit,
                   ObjectProvider<IssuerSettings> issuer) {
        this.tokens = tokens;
        this.users = users;
        this.groups = groups;
        this.audit = audit;
        this.issuer = issuer;
    }

    // ===== Users =====

    @GetMapping(BASE + "/Users")
    ResponseEntity<String> listUsers(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @RequestParam(value = "filter", required = false) String filter,
                                     @RequestParam(value = "startIndex", required = false) String startIndex,
                                     @RequestParam(value = "count", required = false) String count) {
        return door(auth, null, () -> ok(users.list(ScimFilter.parse(filter, USER_FILTERS), number(startIndex, 1),
                number(count, ScimJson.DEFAULT_COUNT), base())));
    }

    @PostMapping(BASE + "/Users")
    ResponseEntity<String> createUser(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                      @RequestBody(required = false) String body) {
        return door(auth, "user:new", () -> {
            ObjectNode made = users.create(json(body), base());
            return new Done(201, made, "user:" + made.path("id").asText(), "create");
        });
    }

    @GetMapping(BASE + "/Users/{id}")
    ResponseEntity<String> getUser(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @PathVariable("id") String id) {
        return door(auth, null, () -> ok(users.get(id, base())));
    }

    @PutMapping(BASE + "/Users/{id}")
    ResponseEntity<String> replaceUser(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                       @PathVariable("id") String id, @RequestBody(required = false) String body) {
        return door(auth, "user:" + id, () -> {
            Boolean before = users.active(id);
            ObjectNode after = users.replace(id, json(body), base());
            return userChanged(id, before, "replace", after);
        });
    }

    @PatchMapping(BASE + "/Users/{id}")
    ResponseEntity<String> patchUser(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @PathVariable("id") String id, @RequestBody(required = false) String body) {
        return door(auth, "user:" + id, () -> {
            Boolean before = users.active(id);
            ObjectNode after = users.patch(id, json(body), base());
            return userChanged(id, before, "patch", after);
        });
    }

    @DeleteMapping(BASE + "/Users/{id}")
    ResponseEntity<String> deleteUser(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                      @PathVariable("id") String id) {
        return door(auth, "user:" + id, () -> {
            users.delete(id);
            return new Done(204, null, "user:" + id, "delete");
        });
    }

    // ===== Groups =====

    @GetMapping(BASE + "/Groups")
    ResponseEntity<String> listGroups(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                      @RequestParam(value = "filter", required = false) String filter,
                                      @RequestParam(value = "startIndex", required = false) String startIndex,
                                      @RequestParam(value = "count", required = false) String count,
                                      @RequestParam(value = "excludedAttributes", required = false) String excluded) {
        return door(auth, null, () -> ok(groups.list(ScimFilter.parse(filter, GROUP_FILTERS), number(startIndex, 1),
                number(count, ScimJson.DEFAULT_COUNT), base(), withMembers(excluded))));
    }

    @PostMapping(BASE + "/Groups")
    ResponseEntity<String> createGroup(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                       @RequestBody(required = false) String body) {
        return door(auth, "group:new", () -> {
            ObjectNode made = groups.create(json(body), base());
            return new Done(201, made, "group:" + made.path("id").asText(), "create");
        });
    }

    @GetMapping(BASE + "/Groups/{id}")
    ResponseEntity<String> getGroup(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                    @PathVariable("id") String id,
                                    @RequestParam(value = "excludedAttributes", required = false) String excluded) {
        return door(auth, null, () -> ok(groups.get(id, base(), withMembers(excluded))));
    }

    @PutMapping(BASE + "/Groups/{id}")
    ResponseEntity<String> replaceGroup(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                        @PathVariable("id") String id, @RequestBody(required = false) String body) {
        return door(auth, "group:" + id, () -> new Done(200, groups.replace(id, json(body), base()), "group:" + id,
                "replace"));
    }

    @PatchMapping(BASE + "/Groups/{id}")
    ResponseEntity<String> patchGroup(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                      @PathVariable("id") String id, @RequestBody(required = false) String body) {
        return door(auth, "group:" + id, () -> new Done(200, groups.patch(id, json(body), base()), "group:" + id,
                "patch"));
    }

    @DeleteMapping(BASE + "/Groups/{id}")
    ResponseEntity<String> deleteGroup(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                       @PathVariable("id") String id) {
        return door(auth, "group:" + id, () -> {
            groups.delete(id);
            return new Done(204, null, "group:" + id, "delete");
        });
    }

    // ===== 문이 무엇을 하는지 =====

    @GetMapping(BASE + "/ServiceProviderConfig")
    ResponseEntity<String> serviceProviderConfig(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return door(auth, null, () -> ok(ScimJson.serviceProviderConfig(base())));
    }

    @GetMapping(BASE + "/ResourceTypes")
    ResponseEntity<String> resourceTypes(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return door(auth, null, () -> ok(listOf(ScimJson.resourceTypes(base()))));
    }

    @GetMapping(BASE + "/ResourceTypes/{id}")
    ResponseEntity<String> resourceType(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                        @PathVariable("id") String id) {
        return door(auth, null, () -> ok(byId(ScimJson.resourceTypes(base()), id, "ResourceType")));
    }

    @GetMapping(BASE + "/Schemas")
    ResponseEntity<String> schemas(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return door(auth, null, () -> ok(listOf(ScimJson.schemas(base()))));
    }

    @GetMapping(BASE + "/Schemas/{id}")
    ResponseEntity<String> schema(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id) {
        return door(auth, null, () -> ok(byId(ScimJson.schemas(base()), id, "Schema")));
    }

    // ===== 문 =====

    /**
     * @param kind 감사 줄의 한 일 — null 이면 읽기라 줄이 없다
     */
    private record Done(int status, ObjectNode body, String target, String kind) {
    }

    private interface Work {
        Done run();
    }

    /** @param target 바꾸는 요청이면 거절을 남길 대상, 읽기면 null */
    private ResponseEntity<String> door(String auth, String target, Work work) {
        switch (tokens.check(auth)) {
            case NOT_ISSUED:
                return answer(404, ScimJson.error(404, null, "no SCIM token is issued, so there is no SCIM door"));
            case REFUSED:
                refused("token", "bearer");
                return ResponseEntity.status(401).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer").contentType(SCIM)
                        .body(ScimJson.error(401, null, "the bearer is not this deployment's SCIM token").toString());
            default:
                break;
        }
        try {
            Done done = work.run();
            if (done.kind() != null) {
                audit.record(new AuditEntry(Instant.now(), null, null, ACTOR, AuditEntry.Action.SCIM_PROVISIONED,
                        done.target(), null, done.kind(), null, null));
            }
            return answer(done.status(), done.body());
        } catch (ScimError e) {
            if (target != null) {
                refused(target, e.code());
            }
            return answer(e.status(), ScimJson.error(e.status(), e.scimType(), e.getMessage()));
        }
    }

    // 해지·복원이 일어난 바꿈은 그 이름으로 남긴다 — 멈춤이 사람 관리에서 가장 묻는 일이다.
    private Done userChanged(String id, Boolean before, String kind, ObjectNode after) {
        boolean now = after.path("active").asBoolean(true);
        String what = before == null || before == now ? kind : now ? "restore" : "stop";
        return new Done(200, after, "user:" + id, what);
    }

    private void refused(String target, String code) {
        audit.record(new AuditEntry(Instant.now(), null, null, ACTOR, AuditEntry.Action.SCIM_REFUSED, target, null,
                code, null, null));
    }

    private static Done ok(ObjectNode body) {
        return new Done(200, body, null, null);
    }

    private static ResponseEntity<String> answer(int status, ObjectNode body) {
        if (body == null) {
            return ResponseEntity.status(status).build();
        }
        return ResponseEntity.status(status).contentType(SCIM).body(body.toString());
    }

    private String base() {
        IssuerSettings settings = issuer.getIfAvailable();
        return settings == null ? BASE : settings.endpoint(BASE);
    }

    private static JsonNode json(String body) {
        if (body == null || body.isBlank()) {
            throw ScimError.invalidSyntax("a JSON body is required");
        }
        try {
            return JsonMappers.DEFAULT.readTree(body);
        } catch (IOException e) {
            throw ScimError.invalidSyntax("the body is not JSON");
        }
    }

    private static int number(String value, int fallback) {
        if (value == null || value.isBlank()) {
            return fallback;
        }
        try {
            return Integer.parseInt(value.strip());
        } catch (NumberFormatException e) {
            throw ScimError.invalidValue("startIndex and count are integers");
        }
    }

    private static boolean withMembers(String excluded) {
        if (excluded == null) {
            return true;
        }
        for (String a : excluded.split(",")) {
            if ("members".equalsIgnoreCase(a.strip())) {
                return false;
            }
        }
        return true;
    }

    private static ObjectNode listOf(List<ObjectNode> all) {
        return ScimJson.list(all, 1, ScimJson.MAX_COUNT, n -> n);
    }

    private static ObjectNode byId(List<ObjectNode> all, String id, String what) {
        return all.stream().filter(n -> n.path("id").asText().equalsIgnoreCase(id)).findFirst()
                .orElseThrow(() -> ScimError.notFound(what));
    }
}
