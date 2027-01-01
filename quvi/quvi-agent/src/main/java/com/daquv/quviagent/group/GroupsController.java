package com.daquv.quviagent.group;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.GroupsApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Group 과 계정이 지닌 Request Attribute 의 면. 행위자는 quring 토큰에서만 읽고, 누가 무엇을 할 수 있는지는 서비스가 그 순간의 계정으로
 * 잰다. 검증기 빈이 없는 배포에서는 모두 401 이다(닫힌 채로 실패한다).
 */
@RestController
class GroupsController {

    private static final String GROUPS = "/api/admin/groups";
    private static final String ATTRIBUTES = "/api/admin/users/{userId}/attributes";

    private final ObjectProvider<IdentityVerifier> identity;
    private final Groups groups;
    private final RequestAttributeAdmin attributeAdmin;

    GroupsController(ObjectProvider<IdentityVerifier> identity, Groups groups, RequestAttributeAdmin attributeAdmin) {
        this.identity = identity;
        this.groups = groups;
        this.attributeAdmin = attributeAdmin;
    }

    // ===== Group =====

    @GetMapping(GROUPS)
    GroupsApi.GroupList list(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return groups.list(actor(auth));
    }

    @PostMapping(path = GROUPS, consumes = MediaType.APPLICATION_JSON_VALUE)
    GroupsApi.Group make(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                         @RequestBody GroupsApi.GroupInput body) {
        return groups.make(actor(auth), body);
    }

    @GetMapping(GROUPS + "/{id}")
    GroupsApi.Group read(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                         @PathVariable("id") String id) {
        return groups.read(actor(auth), id);
    }

    @PostMapping(path = GROUPS + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    GroupsApi.Group change(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("id") String id, @RequestBody GroupsApi.GroupInput body) {
        return groups.change(actor(auth), id, body);
    }

    @PostMapping(GROUPS + "/{id}/delete")
    ResponseEntity<Void> delete(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("id") String id) {
        groups.delete(actor(auth), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(path = GROUPS + "/{id}/members", consumes = MediaType.APPLICATION_JSON_VALUE)
    GroupsApi.Group members(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id, @RequestBody GroupsApi.MembersRequest body) {
        return groups.members(actor(auth), id, body);
    }

    @PostMapping(path = GROUPS + "/{id}/universes", consumes = MediaType.APPLICATION_JSON_VALUE)
    GroupsApi.Group universes(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id, @RequestBody GroupsApi.UniversesRequest body) {
        return groups.universes(actor(auth), id, body);
    }

    @PostMapping(path = GROUPS + "/{id}/restrictions", consumes = MediaType.APPLICATION_JSON_VALUE)
    GroupsApi.Group restrictions(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @PathVariable("id") String id, @RequestBody GroupsApi.Restrictions body) {
        return groups.restrictions(actor(auth), id, body);
    }

    // ===== 계정이 지닌 Request Attribute — Access Admin =====

    @GetMapping(ATTRIBUTES)
    GroupsApi.AttributeList attributes(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                       @PathVariable("userId") String userId) {
        return attributeAdmin.list(actor(auth), userId);
    }

    @PostMapping(path = ATTRIBUTES, consumes = MediaType.APPLICATION_JSON_VALUE)
    GroupsApi.Attribute keep(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("userId") String userId, @RequestBody GroupsApi.AttributeInput body) {
        return attributeAdmin.keep(actor(auth), userId, body.name(), valueOf(body.value()));
    }

    @PostMapping(path = ATTRIBUTES + "/delete", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Void> remove(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("userId") String userId, @RequestBody GroupsApi.AttributeName body) {
        attributeAdmin.remove(actor(auth), userId, body.name());
        return ResponseEntity.noContent().build();
    }

    // ===== 오류 =====

    @ExceptionHandler(GroupRejected.class)
    ResponseEntity<ErrorEnvelope> rejected(GroupRejected e) {
        return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
    }

    @ExceptionHandler(NotSignedIn.class)
    ResponseEntity<ErrorEnvelope> notSignedIn() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return error(HttpStatus.BAD_REQUEST, "request.invalid", "body is not valid JSON of the expected shape");
    }

    private static final class NotSignedIn extends RuntimeException {
        NotSignedIn() {
            super(null, null, false, false);
        }
    }

    private String actor(String auth) {
        IdentityVerifier verifier = identity.getIfAvailable();
        Optional<PersonKey> person = verifier == null ? Optional.empty() : verifier.verify(auth);
        return person.map(PersonKey::userId).orElseThrow(NotSignedIn::new);
    }

    // 글은 글로, 글의 목록은 목록으로 — 다른 모양은 서비스가 거절한다.
    private static Object valueOf(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (value.isTextual()) {
            return value.asText();
        }
        if (value.isArray()) {
            List<Object> out = new ArrayList<>();
            value.forEach(v -> out.add(v.isTextual() ? v.asText() : v));
            return out;
        }
        return value;
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
