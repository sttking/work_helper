package com.daquv.quviagent.settings;

import java.util.Optional;
import java.util.function.Function;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.IdpApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 고객 IdP 연결의 설정 면 — System Admin 만 읽고 고친다. 이 면은 신원을 읽고 결과를 HTTP 로 옮길 뿐이고, 문·검증·감사는
 * {@link IdpConnectionOperations} 가 한다 — 대화의 설정 도구도 같은 서비스를 부른다. secret 은 받기만 하고 돌려주지 않는다.
 */
@RestController
class IdpConnectionController {

    private static final String PATH = "/api/admin/idp/connection";

    private final IdentityVerifier identity;
    private final IdpConnectionOperations operations;

    IdpConnectionController(IdentityVerifier identity, IdpConnectionOperations operations) {
        this.identity = identity;
        this.operations = operations;
    }

    @GetMapping(PATH)
    ResponseEntity<?> view(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, person -> ok(operations.view(person.userId())));
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> save(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestBody IdpApi.ConnectionSave body) {
        return asPerson(auth, person -> ok(operations.save(person.userId(), body)));
    }

    @PostMapping(PATH + "/delete")
    ResponseEntity<?> clear(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return asPerson(auth, person -> ok(operations.clear(person.userId())));
    }

    /** 저장하지 않는다 — 발급자를 주면 그것을, 안 주면 저장된 것을 시험한다. */
    @PostMapping(path = PATH + "/test", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> test(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @RequestBody IdpApi.ConnectionSave body) {
        return asPerson(auth, person -> ok(operations.test(person.userId(), body == null ? null : body.issuerUri())));
    }

    private ResponseEntity<?> asPerson(String auth, Function<PersonKey, ResponseEntity<?>> action) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "identity token required");
        }
        try {
            return action.apply(person.get());
        } catch (SystemAdmins.Refused e) {
            return error(HttpStatus.FORBIDDEN, "auth.forbidden", e.getMessage());
        } catch (SettingRejectedException e) {
            return error(HttpStatus.BAD_REQUEST, "setting.invalidValue", e.getMessage());
        }
    }

    private static <T> ResponseEntity<T> ok(T body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
