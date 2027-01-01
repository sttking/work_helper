package com.daquv.quviagent.session;

import java.util.List;
import java.util.Map;
import java.util.Optional;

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
import com.daquv.quviagent.contract.SessionApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.store.SessionGroupStore;

/** 사람별 Session 그룹 API — 만들기·이름 바꾸기·지우기와 대화의 그룹 지정. */
@RestController
final class SessionGroupController {

    private final IdentityVerifier identity;
    private final SessionGroupStore groups;

    SessionGroupController(IdentityVerifier identity, SessionGroupStore groups) {
        this.identity = identity;
        this.groups = groups;
    }

    @GetMapping(SessionController.PATH + "/session-groups")
    ResponseEntity<?> list(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        List<SessionApi.SessionGroup> items = groups.list(person.get().ownerId()).stream()
                .map(SessionGroupController::toWire)
                .toList();
        return ResponseEntity.ok(new SessionApi.SessionGroupList(items));
    }

    @PostMapping(path = SessionController.PATH + "/session-groups", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> create(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestBody SessionApi.SessionGroupRequest body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            SessionGroupStore.GroupInfo created = groups.create(person.get().ownerId(), body == null ? null : body.name());
            return ResponseEntity.ok(toWire(created));
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, "sessionGroup.invalid", e.getMessage());
        }
    }

    @PostMapping(path = SessionController.PATH + "/session-groups/{groupId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> rename(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("groupId") String groupId,
                             @RequestBody SessionApi.SessionGroupRequest body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            return groups.rename(groupId, person.get().ownerId(), body == null ? null : body.name())
                    .<ResponseEntity<?>>map(g -> ResponseEntity.ok(toWire(g)))
                    .orElseGet(SessionGroupController::notFound);
        } catch (IllegalArgumentException e) {
            return error(HttpStatus.BAD_REQUEST, "sessionGroup.invalid", e.getMessage());
        }
    }

    @PostMapping(path = SessionController.PATH + "/session-groups/{groupId}/delete",
            consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> delete(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("groupId") String groupId) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (!groups.delete(groupId, person.get().ownerId())) {
            return notFound();
        }
        return ResponseEntity.ok(Map.of());
    }

    @PostMapping(path = SessionController.PATH + "/sessions/{id}/group", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> assign(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id,
                             @RequestBody SessionApi.SessionGroupAssignRequest body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        Optional<String> assigned = groups.assign(id, person.get().ownerId(), body == null ? null : body.groupId());
        if (assigned.isEmpty()) {
            return notFound();
        }
        String value = assigned.get().isEmpty() ? null : assigned.get();
        return ResponseEntity.ok(new SessionApi.SessionGroupState(value));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return error(HttpStatus.BAD_REQUEST, "request.invalid", "invalid request body");
    }

    private static SessionApi.SessionGroup toWire(SessionGroupStore.GroupInfo g) {
        return new SessionApi.SessionGroup(g.id(), g.name(), g.createdAt(), g.updatedAt());
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return error(HttpStatus.UNAUTHORIZED, "auth.required", "sign in required");
    }

    private static ResponseEntity<ErrorEnvelope> notFound() {
        return error(HttpStatus.NOT_FOUND, "sessionGroup.notFound", "no such session group");
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new ErrorEnvelope(code, message, null, null));
    }
}
