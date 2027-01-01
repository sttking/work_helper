package com.daquv.quviagent.remotedir;

import java.util.List;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.issuer.AuthCookies;

/**
 * 데스크톱 셸이 읽는 원격 서버 출처 엔드포인트(RD-C7):
 * <ul>
 *   <li>{@code GET /native/ssh-issuer} → {@code {url, email}}</li>
 *   <li>{@code GET /native/command-rules} → {@code {trustedGitOrgs}}</li>
 *   <li>{@code GET /native/hosts} → {@code {available, generatedAt, hosts}}</li>
 *   <li>{@code GET /native/ssh-domains} → {@code {domains}}</li>
 * </ul>
 */
@RestController
class NativeRemoteController {

    private final LoginSessions sessions;
    private final Accounts accounts;
    private final RemoteDirSettings settings;
    private final ReachFileReader reach;
    private final CustomerDomainAccess access;
    private final KeptAccounts kept;

    NativeRemoteController(LoginSessions sessions, Accounts accounts, RemoteDirSettings settings, ReachFileReader reach,
                           CustomerDomainAccess access, KeptAccounts kept) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.settings = settings;
        this.reach = reach;
        this.access = access;
        this.kept = kept;
    }

    public record SshIssuerResponse(String url, String email) {}

    public record CommandRulesResponse(List<String> trustedGitOrgs) {}

    public record SshDomainTarget(String host, int port, String dir) {}

    public record SshDomainJump(String host, int port) {}

    /** {@code canConnect}: whether the app opens the work space of a {@code password} domain; {@code unavailable}: why it does not. */
    public record SshDomainView(String name, String auth, SshDomainTarget target, SshDomainJump jump,
                                ReachFileReader.ReachRow reach, boolean canConnect,
                                @JsonInclude(JsonInclude.Include.NON_NULL) String unavailable) {}

    public record SshDomainsResponse(List<SshDomainView> domains) {}

    @GetMapping("/native/ssh-issuer")
    ResponseEntity<?> sshIssuer(@CookieValue(value = AuthCookies.LOGIN, required = false) String login) {
        Optional<Account> account = signedIn(login);
        if (account.isEmpty()) {
            return unauthorized();
        }
        // quring 에는 email 칸이 없다 — 계정 id 가 사람의 주소다(IdP 로 처음 들어온 계정은 그때의 email). 비밀번호로만 만든 계정의 id 가
        // 주소가 아니면 발급기의 key ID 와 맞지 않아 앱이 인증서를 쓰지 않는다.
        return noStore(new SshIssuerResponse(settings.sshIssuerUrl(), account.get().userId()));
    }

    @GetMapping("/native/command-rules")
    ResponseEntity<?> commandRules(@CookieValue(value = AuthCookies.LOGIN, required = false) String login) {
        Optional<Account> account = signedIn(login);
        if (account.isEmpty()) {
            return unauthorized();
        }
        return noStore(new CommandRulesResponse(settings.trustedGitOrgs()));
    }

    @GetMapping("/native/hosts")
    ResponseEntity<?> hosts(@CookieValue(value = AuthCookies.LOGIN, required = false) String login) {
        Optional<Account> account = signedIn(login);
        if (account.isEmpty()) {
            return unauthorized();
        }
        return noStore(reach.forPerson(account.get().userId()));
    }

    @GetMapping("/native/ssh-domains")
    ResponseEntity<?> sshDomains(@CookieValue(value = AuthCookies.LOGIN, required = false) String login) {
        Optional<Account> account = signedIn(login);
        if (account.isEmpty()) {
            return unauthorized();
        }
        // 이 사람이 쓸 수 있는 도메인만, 그 경로의 행과 함께(RD-I29) — 쓸 수 없는 도메인의 대상·jump 는 답하지 않는다.
        List<SshDomainView> views = access.usableBy(account.get().userId()).stream()
                .map(u -> {
                    CustomerDomainStore.CustomerDomain d = u.domain();
                    boolean password = KeptAccounts.PASSWORD.equals(d.auth());
                    String unavailable = password ? KeptSessions.unavailable(u, kept.has(d.name(), KeptAccounts.Kind.SHARED)) : null;
                    return new SshDomainView(d.name(), d.auth(), new SshDomainTarget(d.statedHost(d.target()), d.targetPort(), d.targetDir()),
                            d.jump() == null ? null : new SshDomainJump(d.statedHost(d.jump()), d.jump().port()), u.row(),
                            password && unavailable == null, unavailable);
                })
                .toList();
        return noStore(new SshDomainsResponse(views));
    }

    private Optional<Account> signedIn(String login) {
        return sessions.peek(login).flatMap(accounts::usable);
    }

    private static ResponseEntity<?> noStore(Object body) {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }

    private static ResponseEntity<ErrorEnvelope> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope("auth.required", "sign in first", false, null));
    }
}
