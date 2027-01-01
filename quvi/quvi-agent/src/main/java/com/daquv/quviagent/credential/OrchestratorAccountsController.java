package com.daquv.quviagent.credential;

import java.util.Optional;
import java.util.function.Function;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.contract.ClaudeAccountsApi;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;
import com.daquv.quviagent.settings.SystemAdmins;

/**
 * 오케스트레이터 계정 풀(claude·codex)을 운영자가 화면에서 다루는 면 — 계정을 더하고 빼고, 정지·재개하고, 대화를 다른 계정으로 옮긴다. 신원
 * 토큰이 있는 System Admin 만 읽고 고친다. 이 면은 신원을 읽고 결과를 HTTP 로 옮길 뿐이고, 문·감사는
 * {@link OrchestratorAccountOperations} 가 한다 — 대화의 설정 도구도 같은 서비스를 부른다.
 */
@RestController
class OrchestratorAccountsController {

    private static final String PATH = "/api/admin/{kind}-accounts";

    private final IdentityVerifier identity;
    private final OrchestratorAccountOperations operations;

    OrchestratorAccountsController(IdentityVerifier identity, OrchestratorAccountOperations operations) {
        this.identity = identity;
        this.operations = operations;
    }

    @GetMapping(PATH)
    ResponseEntity<?> view(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("kind") String kind) {
        return asPerson(auth, person -> ok(operations.overview(person.userId(), OrchestratorAccountOperations.kind(kind))));
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> add(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                          @PathVariable("kind") String kind, @RequestBody ClaudeAccountsApi.AddRequest body) {
        return asPerson(auth, person -> ok(operations.add(person.userId(), OrchestratorAccountOperations.kind(kind),
                body.name(), body.token())));
    }

    @PostMapping(PATH + "/{name}/delete")
    ResponseEntity<?> remove(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("kind") String kind, @PathVariable("name") String name) {
        return asPerson(auth, person -> ok(operations.remove(person.userId(), OrchestratorAccountOperations.kind(kind), name)));
    }

    @PostMapping(PATH + "/{name}/pause")
    ResponseEntity<?> pause(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @PathVariable("kind") String kind, @PathVariable("name") String name) {
        return asPerson(auth, person -> ok(operations.pause(person.userId(), OrchestratorAccountOperations.kind(kind), name)));
    }

    @PostMapping(PATH + "/{name}/resume")
    ResponseEntity<?> resume(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("kind") String kind, @PathVariable("name") String name) {
        return asPerson(auth, person -> ok(operations.resume(person.userId(), OrchestratorAccountOperations.kind(kind), name)));
    }

    @PostMapping(path = PATH + "/{name}/reassign", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> reassign(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @PathVariable("kind") String kind, @PathVariable("name") String name,
                               @RequestBody ClaudeAccountsApi.ReassignRequest body) {
        return asPerson(auth, person -> ok(operations.reassign(person.userId(), OrchestratorAccountOperations.kind(kind),
                name, body.to())));
    }

    @ExceptionHandler(OrchestratorAccounts.Rejected.class)
    ResponseEntity<ErrorEnvelope> rejected(OrchestratorAccounts.Rejected e) {
        HttpStatus status = "claudeAccount.unknown".equals(e.code()) ? HttpStatus.NOT_FOUND
                : "claudeAccount.exists".equals(e.code()) ? HttpStatus.CONFLICT : HttpStatus.BAD_REQUEST;
        return error(status, e.code(), e.getMessage());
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
