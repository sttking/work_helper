package com.daquv.quviagent.scim;

import java.time.Instant;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.IdpApi;
import com.daquv.quviagent.group.GroupRejected;
import com.daquv.quviagent.group.IdpMappings;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.relay.AuditLog;

/**
 * Access Admin 이 고객사 IdP 를 위해 두는 것 — SCIM 토큰(내기·갈기·걷기)과 IdP 의 어느 값이 지닌 Request Attribute 가 되는지·그룹 클레임.
 * 행위자는 quring 토큰에서만 읽는다. 검증기 빈이 없는 배포에서는 모두 401 이다.
 */
@RestController
class IdpAdminController {

    private static final String TOKEN = "/api/admin/scim/token";
    private static final String MAPPINGS = "/api/admin/idp/mappings";

    private final ObjectProvider<IdentityVerifier> identity;
    private final ScimTokenAdmin admin;

    IdpAdminController(ObjectProvider<IdentityVerifier> identity, ScimTokenAdmin admin) {
        this.identity = identity;
        this.admin = admin;
    }

    // ===== SCIM 토큰 =====

    @GetMapping(TOKEN)
    IdpApi.ScimToken token(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return admin.status(actor(auth));
    }

    /** 내거나 갈아 끼운다 — 토큰은 이 답에만 있다. */
    @PostMapping(TOKEN)
    ResponseEntity<IdpApi.ScimTokenIssued> issue(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(admin.issue(actor(auth)));
    }

    @PostMapping(TOKEN + "/delete")
    ResponseEntity<Void> revoke(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        admin.revoke(actor(auth));
        return ResponseEntity.noContent().build();
    }

    // ===== IdP 값의 매핑 =====

    @GetMapping(MAPPINGS)
    IdpApi.Mappings mappings(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return admin.mappings(actor(auth));
    }

    @PostMapping(path = MAPPINGS, consumes = MediaType.APPLICATION_JSON_VALUE)
    IdpApi.Mappings replace(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @RequestBody IdpApi.Mappings body) {
        return admin.replaceMappings(actor(auth), body);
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

    @ExceptionHandler(ScimTokenAdmin.Refused.class)
    ResponseEntity<ErrorEnvelope> forbidden(ScimTokenAdmin.Refused e) {
        return error(HttpStatus.FORBIDDEN, "auth.forbidden", e.getMessage());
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

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
