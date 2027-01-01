package com.daquv.quviagent.sandbox;

import java.util.Optional;
import java.util.function.Function;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.adapter.SandboxTier;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.SandboxProfilesApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.settings.SystemAdmins;
import com.daquv.quviagent.store.SessionStore;

/**
 * 샌드박스 프로필의 면 — System Admin 이 프로필을 등록하고, 대화를 만든 사람이 그 대화가 쓸 프로필을 고른다. 이 면은 신원을 읽고 결과를
 * HTTP 로 옮길 뿐이고 문·검증·감사는 {@link SandboxProfiles} 가 한다 — 대화의 설정 도구도 같은 서비스를 부른다.
 */
@RestController
class SandboxProfilesController {

    private static final String ADMIN = "/api/admin/sandbox-profiles";
    private static final String SESSION = "/api/sessions/{id}/sandbox";

    private final IdentityVerifier identity;
    private final SandboxProfiles profiles;
    private final SessionStore sessions;
    private final Executor executor;

    SandboxProfilesController(IdentityVerifier identity, SandboxProfiles profiles, SessionStore sessions,
                              Executor executor) {
        this.identity = identity;
        this.profiles = profiles;
        this.sessions = sessions;
        this.executor = executor;
    }

    // ===== System Admin =====

    @GetMapping(ADMIN)
    ResponseEntity<?> view(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asAdmin(auth, person -> ok(profiles.view(person.userId())));
    }

    @PostMapping(path = ADMIN, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> create(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestBody SandboxProfilesApi.ProfileSave body) {
        return asAdmin(auth, person -> ok(profiles.create(person.userId(), body)));
    }

    @PostMapping(path = ADMIN + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> update(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody SandboxProfilesApi.ProfileSave body) {
        return asAdmin(auth, person -> ok(profiles.update(person.userId(), id, body)));
    }

    @PostMapping(path = ADMIN + "/{id}/delete")
    ResponseEntity<?> delete(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id) {
        return asAdmin(auth, person -> ok(profiles.delete(person.userId(), id)));
    }

    // ===== 대화 =====

    /** 이 대화에 고를 수 있는 프로필과 지금 고른 것 — 대화의 참가자가 읽는다. */
    @GetMapping(SESSION)
    ResponseEntity<?> offered(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (sessions.find(id, person.get().ownerId()).isEmpty()) {
            return error(HttpStatus.NOT_FOUND, "session.notFound", "no such session");
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(profiles.offered(id));
    }

    /** 대화를 만든 사람만 고른다. 컨테이너는 다음 호출에서 그 환경으로 바뀌고 작업 공간은 그대로다. */
    @PostMapping(path = SESSION, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> choose(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody(required = false) SandboxProfilesApi.Choice body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        Optional<SessionStore.SessionInfo> session = sessions.find(id, person.get().ownerId());
        if (session.isEmpty()) {
            return error(HttpStatus.NOT_FOUND, "session.notFound", "no such session");
        }
        if (!person.get().ownerId().equals(session.get().ownerId())) {
            return error(HttpStatus.FORBIDDEN, "auth.forbidden", "only the person who made the session chooses its sandbox");
        }
        if (executor.tier() != SandboxTier.TIER_1) {
            return error(HttpStatus.CONFLICT, "sandbox.unavailable", "this deployment runs no sandbox container");
        }
        try {
            profiles.choose(id, body == null ? null : body.name());
        } catch (SandboxProfiles.Rejected e) {
            return error(HttpStatus.BAD_REQUEST, "setting.invalidValue", e.getMessage());
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(profiles.offered(id));
    }

    // ===== 돕는 것 =====

    private ResponseEntity<?> asAdmin(String auth, Function<PersonKey, ResponseEntity<?>> action) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        try {
            return action.apply(person.get());
        } catch (SystemAdmins.Refused e) {
            return error(HttpStatus.FORBIDDEN, "auth.forbidden", e.getMessage());
        } catch (SandboxProfiles.Rejected e) {
            return error(HttpStatus.BAD_REQUEST, "setting.invalidValue", e.getMessage());
        }
    }

    private static ResponseEntity<SandboxProfilesApi.Admin> ok(SandboxProfilesApi.Admin body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
