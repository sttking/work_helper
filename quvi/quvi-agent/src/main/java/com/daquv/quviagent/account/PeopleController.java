package com.daquv.quviagent.account;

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
import com.daquv.quviagent.contract.PeopleApi;
import com.daquv.quviagent.group.GroupRejected;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 사람·내장 역할·내장 역할의 IdP 매핑·Signup Code 의 면. 행위자는 quring 토큰에서만 읽고, 누가 무엇을 할 수 있는지는 서비스가
 * 그 순간의 계정으로 잰다. 검증기 빈이 없는 배포에서는 모두 401 이다(닫힌 채로 실패한다).
 */
@RestController
class PeopleController {

    private static final String USERS = "/api/admin/users";
    private static final String MAPPINGS = "/api/admin/role-idp-mappings";
    private static final String CODES = "/api/admin/signup-codes";

    private final ObjectProvider<IdentityVerifier> identity;
    private final People people;
    private final SignupCodes signupCodes;
    private final RoleIdpMappings roleMappings;

    PeopleController(ObjectProvider<IdentityVerifier> identity, People people, SignupCodes signupCodes,
                     RoleIdpMappings roleMappings) {
        this.identity = identity;
        this.people = people;
        this.signupCodes = signupCodes;
        this.roleMappings = roleMappings;
    }

    @GetMapping("/api/me")
    PeopleApi.Me me(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return people.me(actor(auth));
    }

    // ===== 계정 =====

    @GetMapping(USERS)
    PeopleApi.AccountList list(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return people.list(actor(auth));
    }

    @PostMapping(path = USERS, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PeopleApi.AccountIssued> create(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody PeopleApi.AccountInput body) {
        return secret(people.create(actor(auth), body));
    }

    @PostMapping(path = USERS + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    PeopleApi.Account update(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody PeopleApi.AccountInput body) {
        return people.update(actor(auth), id, body);
    }

    @PostMapping(path = USERS + "/{id}/roles", consumes = MediaType.APPLICATION_JSON_VALUE)
    PeopleApi.Account roles(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("id") String id, @RequestBody PeopleApi.RolesRequest body) {
        return people.replaceRoles(actor(auth), id, body.roles());
    }

    @PostMapping(path = USERS + "/{id}/expiry", consumes = MediaType.APPLICATION_JSON_VALUE)
    PeopleApi.Account expiry(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody PeopleApi.ExpiryRequest body) {
        return people.changeExpiry(actor(auth), id, body.expiresAt());
    }

    @PostMapping(path = USERS + "/{id}/ui-probe", consumes = MediaType.APPLICATION_JSON_VALUE)
    PeopleApi.Account uiProbe(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id, @RequestBody PeopleApi.UiProbeRequest body) {
        return people.changeUiProbe(actor(auth), id, body.mode());
    }

    @PostMapping(USERS + "/{id}/revoke")
    PeopleApi.Account revoke(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id) {
        return people.revoke(actor(auth), id);
    }

    @PostMapping(USERS + "/{id}/restore")
    PeopleApi.Account restore(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id) {
        return people.restore(actor(auth), id);
    }

    @PostMapping(USERS + "/{id}/delete")
    ResponseEntity<Void> delete(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("id") String id) {
        people.delete(actor(auth), id);
        return ResponseEntity.noContent().build();
    }

    @PostMapping(USERS + "/{id}/reset-password")
    ResponseEntity<PeopleApi.PasswordIssued> resetPassword(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @PathVariable("id") String id) {
        return secret(people.resetPassword(actor(auth), id));
    }

    @PostMapping(USERS + "/{id}/remove-password")
    PeopleApi.Account removePassword(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @PathVariable("id") String id) {
        return people.removePassword(actor(auth), id);
    }

    @PostMapping(USERS + "/{id}/reset-second-factor")
    PeopleApi.Account resetSecondFactor(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                        @PathVariable("id") String id) {
        return people.resetSecondFactor(actor(auth), id);
    }

    // ===== 내장 역할과 그 IdP 매핑 =====

    @GetMapping("/api/admin/roles")
    PeopleApi.BuiltInRoleList builtInRoles(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return people.builtInRoles(actor(auth));
    }

    @GetMapping(MAPPINGS)
    PeopleApi.RoleIdpMappingList mappings(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return roleMappings.list(actor(auth));
    }

    @PostMapping(path = MAPPINGS, consumes = MediaType.APPLICATION_JSON_VALUE)
    PeopleApi.RoleIdpMappingList replaceMappings(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody PeopleApi.RoleIdpMappingsRequest body) {
        return roleMappings.replace(actor(auth), body.mappings());
    }

    @PostMapping(path = MAPPINGS + "/preview", consumes = MediaType.APPLICATION_JSON_VALUE)
    PeopleApi.RoleIdpPreview previewMappings(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody PeopleApi.RoleIdpPreviewRequest body) {
        return roleMappings.preview(actor(auth), body.mappings(), body.attributes());
    }

    // ===== Signup Code =====

    @GetMapping(CODES)
    PeopleApi.SignupCodeList signupCodes(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return signupCodes.list(actor(auth));
    }

    @PostMapping(path = CODES, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PeopleApi.SignupCodeIssued> issue(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
            @RequestBody PeopleApi.SignupCodeInput body) {
        return secret(signupCodes.issue(actor(auth), body));
    }

    @PostMapping(CODES + "/{id}/delete")
    PeopleApi.SignupCode revokeCode(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                    @PathVariable("id") String id) {
        return signupCodes.revoke(actor(auth), id);
    }

    // ===== 오류 =====

    @ExceptionHandler(CustomRoles.Rejected.class)
    ResponseEntity<ErrorEnvelope> rejected(CustomRoles.Rejected e) {
        return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
    }

    @ExceptionHandler(GroupRejected.class)
    ResponseEntity<ErrorEnvelope> groupRejected(GroupRejected e) {
        return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
    }

    @ExceptionHandler(AuthRejected.class)
    ResponseEntity<ErrorEnvelope> authRejected(AuthRejected e) {
        return error(HttpStatus.valueOf(e.status()), e.code(), e.getMessage());
    }

    @ExceptionHandler(NotSignedIn.class)
    ResponseEntity<ErrorEnvelope> notSignedIn() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                .contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(AuthRejected.NOT_SIGNED_IN, "identity token required", null, null));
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

    // 비밀번호·코드 원문을 싣는 답 — 어느 캐시에도 남지 않게.
    private static <T> ResponseEntity<T> secret(T body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
