package com.daquv.quviagent.mcpregistry;

import java.util.Optional;
import java.util.function.Function;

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
import com.daquv.quviagent.contract.McpServersApi;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 계약 {@code web-agent/mcp-server*} 의 면 — 관리자 등록/점검/삭제와 사용자별 PERSONAL_KEY 자격 증명 관리를 제공한다.
 */
@RestController
class McpServersController {

    private static final String SERVERS = "/api/admin/mcp-servers";
    private static final String PROBES = "/api/admin/mcp-server-probes";
    private static final String MY_CREDENTIALS = "/api/mcp-servers/my-credentials";
    private static final String MY_CONNECTIONS = "/api/mcp-servers/my-connections";
    private static final String MY_CREDENTIAL = "/api/mcp-servers/{name}/my-credential";

    private final ObjectProvider<IdentityVerifier> identity;
    private final McpServers servers;
    private final MyConnections connections;

    McpServersController(ObjectProvider<IdentityVerifier> identity, McpServers servers, MyConnections connections) {
        this.identity = identity;
        this.servers = servers;
        this.connections = connections;
    }

    @GetMapping(SERVERS)
    ResponseEntity<?> list(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return signedIn(auth, person -> ResponseEntity.ok(new McpServersApi.McpServerList(servers.list(person))));
    }

    @PostMapping(path = SERVERS, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> register(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                               @RequestBody McpServersApi.McpServerInput body) {
        return signedIn(auth, person -> ResponseEntity.ok(servers.register(person, body)));
    }

    @PostMapping(path = PROBES, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> probe(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                            @RequestBody McpServersApi.McpServerProbeInput body) {
        return signedIn(auth, person -> ResponseEntity.ok(servers.probe(person, body.address(), body.authMode())));
    }

    @PostMapping(path = SERVERS + "/{name}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> edit(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                           @PathVariable("name") String name, @RequestBody McpServersApi.McpServerEdit body) {
        return signedIn(auth, person -> ResponseEntity.ok(servers.edit(person, name, body.asksBeforeWrites())));
    }

    @PostMapping(SERVERS + "/{name}/delete")
    ResponseEntity<?> remove(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                             @PathVariable("name") String name) {
        return signedIn(auth, person -> {
            servers.remove(person, name);
            return ResponseEntity.noContent().build();
        });
    }

    @GetMapping(MY_CREDENTIALS)
    ResponseEntity<?> listMyCredentials(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return signedIn(auth, person -> ResponseEntity.ok(
                new McpServersApi.PersonalCredentialList(servers.listMyCredentials(person))));
    }

    /** 대화의 계정 연결 카드가 읽는다 — 묻는 사람 자신의 것만이고, 다른 사람을 가리키는 인자가 없다. */
    @GetMapping(MY_CONNECTIONS)
    ResponseEntity<?> listMyConnections(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        return signedIn(auth, person -> ResponseEntity.ok(
                new McpServersApi.PersonalConnectionList(connections.of(person))));
    }

    @PostMapping(path = MY_CREDENTIAL, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> saveMyCredential(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                       @PathVariable("name") String name,
                                       @RequestBody McpServersApi.PersonalCredentialInput body) {
        return signedIn(auth, person -> ResponseEntity.ok(
                servers.saveMyCredential(person, name, body == null ? null : body.secret())));
    }

    @PostMapping(MY_CREDENTIAL + "/delete")
    ResponseEntity<?> deleteMyCredential(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                         @PathVariable("name") String name) {
        return signedIn(auth, person -> {
            servers.deleteMyCredential(person, name);
            return ResponseEntity.noContent().build();
        });
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return error(HttpStatus.BAD_REQUEST.value(), "request.invalid", "body is not valid JSON of the expected shape");
    }

    private ResponseEntity<?> signedIn(String auth, Function<String, ResponseEntity<?>> action) {
        IdentityVerifier verifier = identity.getIfAvailable();
        Optional<PersonKey> person = verifier == null ? Optional.empty() : verifier.verify(auth);
        if (person.isEmpty()) {
            return ResponseEntity.status(HttpStatus.UNAUTHORIZED).header(HttpHeaders.WWW_AUTHENTICATE, "Bearer")
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorEnvelope("auth.required", "identity token required", null, null));
        }
        try {
            return action.apply(person.get().userId());
        } catch (McpServers.Refused e) {
            return error(e.status(), e.code(), e.getMessage());
        }
    }

    private static ResponseEntity<ErrorEnvelope> error(int status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
