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

import com.daquv.quviagent.contract.AccessApi;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.permission.Permission;
import com.daquv.quviagent.permission.PermissionCatalog;

/**
 * 선언된 권한 목록과 Custom Role 의 정의 — Access Admin 의 면. 검증기 빈이 없는 배포에서는 모두 401 이다(닫힌 채로 실패한다).
 */
@RestController
class CustomRolesController {

    private static final String ROLES = "/api/admin/custom-roles";

    private final ObjectProvider<IdentityVerifier> identity;
    private final CustomRoles customRoles;
    private final PermissionCatalog catalog;

    CustomRolesController(ObjectProvider<IdentityVerifier> identity, CustomRoles customRoles,
                          PermissionCatalog catalog) {
        this.identity = identity;
        this.customRoles = customRoles;
        this.catalog = catalog;
    }

    @GetMapping("/api/admin/permissions")
    ResponseEntity<?> permissions(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        String actor = actor(auth);
        customRoles.requireAccessAdmin(actor);
        return ResponseEntity.ok(new AccessApi.PermissionList(catalog.all().stream()
                .map(CustomRolesController::view).toList()));
    }

    @GetMapping(ROLES)
    ResponseEntity<?> list(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return ResponseEntity.ok(new AccessApi.CustomRoleList(customRoles.list(actor(auth))));
    }

    @PostMapping(path = ROLES, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> create(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @RequestBody AccessApi.CustomRoleInput body) {
        return ResponseEntity.ok(customRoles.create(actor(auth), body));
    }

    @PostMapping(path = ROLES + "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> update(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("id") String id, @RequestBody AccessApi.CustomRoleInput body) {
        return ResponseEntity.ok(customRoles.update(actor(auth), id, body));
    }

    @PostMapping(path = ROLES + "/{id}/holders", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> holders(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("id") String id, @RequestBody AccessApi.HoldersRequest body) {
        return ResponseEntity.ok(customRoles.replaceHolders(actor(auth), id, body.holders()));
    }

    @PostMapping(path = ROLES + "/{id}/idp-mappings", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> idpMappings(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                  @PathVariable("id") String id, @RequestBody AccessApi.IdpMappingsRequest body) {
        return ResponseEntity.ok(customRoles.replaceIdpMappings(actor(auth), id, body.mappings()));
    }

    @ExceptionHandler(CustomRoles.Rejected.class)
    ResponseEntity<ErrorEnvelope> rejected(CustomRoles.Rejected e) {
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

    private static AccessApi.PermissionView view(Permission p) {
        return new AccessApi.PermissionView(p.name(), p.component(), p.description());
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
