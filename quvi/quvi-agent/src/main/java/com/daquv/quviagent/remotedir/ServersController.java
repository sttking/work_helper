package com.daquv.quviagent.remotedir;

import java.util.List;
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

import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.identity.IdentityVerifier;
import com.daquv.quviagent.identity.PersonKey;

/**
 * 서버 화면의 길(RD-C6) — 읽기는 누구나 자기 것을, 쓰기는 관리자만. 쓰기는 {@code {ok:true, …}} 또는 400 {@code {ok:false, reason}},
 * 관리자가 아니면 403 이다.
 *
 * <p>트랩: 보관 계정의 몸은 비밀이다 — 어떤 답·거절·로그에도 되돌리지 않는다. 답은 도메인의 화면 값(사용자 이름과 비밀의 종류)뿐이다.
 */
@RestController
class ServersController {

    private final IdentityVerifier identity;
    private final ServerManagers managers;
    private final SealedAccounts sealed;

    ServersController(IdentityVerifier identity, ServerManagers managers, SealedAccounts sealed) {
        this.sealed = sealed;
        this.identity = identity;
        this.managers = managers;
    }

    public record UserInput(String userId) {}

    public record PatternInput(String pattern) {}

    /** 한 다리의 계정 — 사용자 이름과 비밀번호나 개인 키(그 키 암호) 가운데 하나. */
    public record LegInput(String username, String password, String privateKey, String passphrase) {

        KeptAccounts.Leg leg() {
            return new KeptAccounts.Leg(username, password, privateKey, passphrase);
        }

        @Override
        public String toString() {
            return "LegInput[" + username + "]";
        }
    }

    /** {@code jump} — 도메인에 점프 호스트가 있을 때 그 계정. {@code sudoPassword} — 비면 sudo 에 답하지 않는다. */
    public record AccountInput(String username, String password, String privateKey, String passphrase, LegInput jump,
                               String sudoPassword) {

        KeptAccounts.Input input() {
            return new KeptAccounts.Input(new KeptAccounts.Leg(username, password, privateKey, passphrase),
                    jump == null ? null : jump.leg(), sudoPassword);
        }

        @Override
        public String toString() {
            return "AccountInput[" + username + ", jump=" + jump + "]";
        }
    }

    public record DomainAnswer(boolean ok, ServerManagers.CustomerServer domain) {}

    public record PatternsAnswer(boolean ok, List<String> alwaysAsk) {}

    public record SwitchInput(Boolean enabled) {}

    public record UsersAnswer(boolean ok, ServerManagers.DomainUsers users) {}

    public record BoxesAnswer(boolean ok, boolean canManage, boolean available, boolean mine,
                              List<ServerManagers.BoxRow> boxes, List<ServerManagers.PersonSwitch> people) {

        static BoxesAnswer of(ServerManagers.BoxesView v) {
            return new BoxesAnswer(true, v.canManage(), v.available(), v.mine(), v.boxes(), v.people());
        }
    }

    public record Refusal(boolean ok, String reason) {}

    public record Presence(boolean shown) {}

    @GetMapping("/api/servers")
    ResponseEntity<?> view(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return noStore(managers.view(person.get().userId()));
    }

    /** 서버의 명령이 보관 계정을 이 quring 앞으로 암호화할 때 쓰는 age recipient — 공개 키라 로그인을 묻지 않는다. */
    @GetMapping(path = "/api/servers/account-recipient", produces = MediaType.TEXT_PLAIN_VALUE)
    ResponseEntity<String> accountRecipient() {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(sealed.recipient() + "\n");
    }

    @GetMapping("/api/servers/presence")
    ResponseEntity<?> presence(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return noStore(new Presence(managers.shown(person.get().userId())));
    }

    @GetMapping("/api/servers/boxes")
    ResponseEntity<?> boxes(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return noStore(BoxesAnswer.of(managers.boxes(person.get().userId())));
    }

    @PostMapping("/api/servers/domains/{name}/users")
    ResponseEntity<?> addUser(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                              @PathVariable("name") String name, @RequestBody(required = false) UserInput body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return users(managers.addDomainUser(person.get().userId(), name, body == null ? null : body.userId()));
    }

    @PostMapping("/api/servers/domains/{name}/users/{userId}/delete")
    ResponseEntity<?> removeUser(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @PathVariable("name") String name, @PathVariable("userId") String userId) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return users(managers.removeDomainUser(person.get().userId(), name, userId));
    }

    @PostMapping("/api/servers/boxes/{host}/switch")
    ResponseEntity<?> boxSwitch(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                @PathVariable("host") String host, @RequestBody(required = false) SwitchInput body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (body == null || body.enabled() == null) {
            return refused(ServerManagers.EMPTY);
        }
        return boxes(managers.setBoxSwitch(person.get().userId(), host, body.enabled()));
    }

    @PostMapping("/api/servers/people/{userId}/switch")
    ResponseEntity<?> personSwitch(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                   @PathVariable("userId") String userId, @RequestBody(required = false) SwitchInput body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        if (body == null || body.enabled() == null) {
            return refused(ServerManagers.EMPTY);
        }
        return boxes(managers.setPersonSwitch(person.get().userId(), userId, body.enabled()));
    }

    @PostMapping("/api/servers/domains/{name}/account")
    ResponseEntity<?> setAccount(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                 @PathVariable("name") String name, @RequestBody(required = false) AccountInput body) {
        return setAccount(auth, name, body, KeptAccounts.Kind.SHARED);
    }

    @PostMapping("/api/servers/domains/{name}/account/delete")
    ResponseEntity<?> removeAccount(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                    @PathVariable("name") String name) {
        return removeAccount(auth, name, KeptAccounts.Kind.SHARED);
    }

    @PostMapping("/api/servers/domains/{name}/agent-account")
    ResponseEntity<?> setAgentAccount(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                      @PathVariable("name") String name, @RequestBody(required = false) AccountInput body) {
        return setAccount(auth, name, body, KeptAccounts.Kind.AGENT);
    }

    @PostMapping("/api/servers/domains/{name}/agent-account/delete")
    ResponseEntity<?> removeAgentAccount(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                         @PathVariable("name") String name) {
        return removeAccount(auth, name, KeptAccounts.Kind.AGENT);
    }

    @PostMapping("/api/servers/domains/{name}/hostkey/delete")
    ResponseEntity<?> forgetHostKeys(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                     @PathVariable("name") String name) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return domain(managers.forgetHostKeys(person.get().userId(), name));
    }

    @PostMapping("/api/servers/domains/{name}/always-ask")
    ResponseEntity<?> addDomainPattern(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                       @PathVariable("name") String name, @RequestBody(required = false) PatternInput body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return patterns(managers.addDomainPattern(person.get().userId(), name, body == null ? null : body.pattern()));
    }

    @PostMapping("/api/servers/domains/{name}/always-ask/delete")
    ResponseEntity<?> removeDomainPattern(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                          @PathVariable("name") String name, @RequestBody(required = false) PatternInput body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return patterns(managers.removeDomainPattern(person.get().userId(), name, body == null ? null : body.pattern()));
    }

    @PostMapping("/api/servers/boxes/{host}/always-ask")
    ResponseEntity<?> addBoxPattern(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                    @PathVariable("host") String host, @RequestBody(required = false) PatternInput body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return boxes(managers.addBoxPattern(person.get().userId(), host, body == null ? null : body.pattern()));
    }

    @PostMapping("/api/servers/boxes/{host}/always-ask/delete")
    ResponseEntity<?> removeBoxPattern(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String auth,
                                       @PathVariable("host") String host, @RequestBody(required = false) PatternInput body) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return boxes(managers.removeBoxPattern(person.get().userId(), host, body == null ? null : body.pattern()));
    }

    private ResponseEntity<?> setAccount(String auth, String name, AccountInput body, KeptAccounts.Kind kind) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return domain(managers.setAccount(person.get().userId(), name, kind, body == null ? null : body.input()));
    }

    private ResponseEntity<?> removeAccount(String auth, String name, KeptAccounts.Kind kind) {
        Optional<PersonKey> person = identity.verify(auth);
        if (person.isEmpty()) {
            return unauthorized();
        }
        return domain(managers.removeAccount(person.get().userId(), name, kind));
    }

    // 읽지 못한 몸의 오류 문장은 몸의 조각을 실을 수 있다 — 계정의 몸이면 비밀이므로 이유 코드만 답하고 로그에 남기지 않는다.
    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<?> unreadable() {
        return refused(ServerManagers.EMPTY);
    }

    private static ResponseEntity<?> domain(ServerManagers.Outcome<ServerManagers.CustomerServer> o) {
        return o.isOk() ? noStore(new DomainAnswer(true, o.value())) : failed(o);
    }

    private static ResponseEntity<?> patterns(ServerManagers.Outcome<List<String>> o) {
        return o.isOk() ? noStore(new PatternsAnswer(true, o.value())) : failed(o);
    }

    private static ResponseEntity<?> users(ServerManagers.Outcome<ServerManagers.DomainUsers> o) {
        return o.isOk() ? noStore(new UsersAnswer(true, o.value())) : failed(o);
    }

    private static ResponseEntity<?> boxes(ServerManagers.Outcome<ServerManagers.BoxesView> o) {
        return o.isOk() ? noStore(BoxesAnswer.of(o.value())) : failed(o);
    }

    private static ResponseEntity<?> failed(ServerManagers.Outcome<?> o) {
        if (o.forbidden()) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).contentType(MediaType.APPLICATION_JSON)
                    .body(new Refusal(false, "forbidden"));
        }
        return refused(o.reason());
    }

    private static ResponseEntity<?> refused(String reason) {
        return ResponseEntity.badRequest().contentType(MediaType.APPLICATION_JSON).body(new Refusal(false, reason));
    }

    private static ResponseEntity<?> noStore(Object body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(AuthRejected.NOT_SIGNED_IN, "identity token required", null, null));
    }
}
