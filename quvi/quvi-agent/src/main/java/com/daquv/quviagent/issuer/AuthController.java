package com.daquv.quviagent.issuer;

import java.net.URI;
import java.util.List;
import java.util.Optional;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.account.IdpLogin;
import com.daquv.quviagent.account.LoginService;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.account.LoginStep;
import com.daquv.quviagent.account.TotpEnrollment;
import com.daquv.quviagent.account.UiProbe;
import com.daquv.quviagent.account.UiProbeMode;
import com.daquv.quviagent.contract.AuthApi;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.relay.AuditEntry;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 로그인의 면 — 비밀번호·2차 인증·강제 비밀번호 변경·가입·IdP 로그인·로그아웃, 그리고 로그인 세션으로 화면이 쓸 access token 을
 * 받아 가는 {@code POST /api/auth/token}. 로그인이 끝나면 세션 쿠키(HttpOnly)가 서고, 화면은 그 쿠키로 짧은 access token 을 받아
 * {@code Authorization: Bearer} 로 나머지 API 를 부른다.
 *
 * <p>계약: 응답 본문에 세션 쿠키·비밀번호·코드를 싣지 않는다(복구 코드만 등록을 끝낼 때 한 번). 토큰은 찍는 순간 계정을 다시 보고
 * 쓸 수 없으면 세션을 닫고 거절한다.
 */
@RestController
class AuthController {

    private final LoginService login;
    private final LoginSessions sessions;
    private final Accounts accounts;
    private final AccessTokens tokens;
    private final IssuerSettings settings;
    private final AccountAudit audit;
    private final UiProbe uiProbe;
    private final IdpLogins idp;
    private final boolean secureCookie;

    AuthController(LoginService login, LoginSessions sessions, Accounts accounts, AccessTokens tokens,
                   IssuerSettings settings, AccountAudit audit, UiProbe uiProbe, IdpLogins idp,
                   @Value("${quvi.agent.login.secure-cookie:true}") boolean secureCookie) {
        this.login = login;
        this.sessions = sessions;
        this.accounts = accounts;
        this.tokens = tokens;
        this.settings = settings;
        this.audit = audit;
        this.uiProbe = uiProbe;
        this.idp = idp;
        this.secureCookie = secureCookie;
    }

    @GetMapping("/api/auth/options")
    AuthApi.AuthOptions options() {
        IdpLogin provider = idp.current().orElse(null);
        return new AuthApi.AuthOptions(login.passwordLoginEnabled(), login.signupEnabled(),
                provider == null ? null : provider.displayName());
    }

    @PostMapping(path = "/api/auth/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> password(HttpServletRequest request, @RequestBody AuthApi.LoginRequest body) {
        return step(login.password(body.loginId(), body.password(), AuthCookies.read(request, AuthCookies.LOGIN)), null);
    }

    @PostMapping(path = "/api/auth/second-factor", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> secondFactor(HttpServletRequest request, @RequestBody AuthApi.CodeRequest body) {
        return step(login.secondFactor(body.ticket(), body.code(), AuthCookies.read(request, AuthCookies.LOGIN)), null);
    }

    /** 로그인 단계의 ticket 으로, 또는 ticket 없이 로그인한 세션으로 등록을 시작한다. */
    @PostMapping(path = "/api/auth/second-factor/enroll", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> beginEnrollment(HttpServletRequest request, @RequestBody AuthApi.TicketRequest body) {
        String ticket = body.ticket();
        if (ticket == null || ticket.isBlank()) {
            Optional<String> userId = sessions.resolve(AuthCookies.read(request, AuthCookies.LOGIN))
                    .filter(id -> accounts.usable(id).isPresent());
            if (userId.isEmpty()) {
                return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "sign in first");
            }
            ticket = login.enrollmentTicket(userId.get());
        }
        TotpEnrollment enrollment = login.beginEnrollment(ticket);
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new AuthApi.EnrollmentStart(enrollment.secret(), enrollment.uri(), ticket));
    }

    @PostMapping(path = "/api/auth/second-factor/enroll/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> confirmEnrollment(HttpServletRequest request, @RequestBody AuthApi.CodeRequest body) {
        LoginService.Enrolled done = login.confirmEnrollment(body.ticket(), body.code(),
                AuthCookies.read(request, AuthCookies.LOGIN));
        return step(done.step(), done.recoveryCodes());
    }

    @PostMapping(path = "/api/auth/password", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> changePassword(HttpServletRequest request, @RequestBody AuthApi.PasswordRequest body) {
        return step(login.changeRequiredPassword(body.ticket(), body.password(),
                AuthCookies.read(request, AuthCookies.LOGIN)), null);
    }

    @PostMapping(path = "/api/auth/signup", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> signup(@RequestBody AuthApi.SignupRequest body) {
        login.signup(body.signupCode(), body.loginId(), body.name(), body.password());
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/api/auth/logout")
    ResponseEntity<?> logout(HttpServletRequest request) {
        String cookie = AuthCookies.read(request, AuthCookies.LOGIN);
        sessions.resolve(cookie).ifPresent(userId -> audit.record(userId, AuditEntry.Action.LOGOUT, "user", "OK"));
        sessions.close(cookie);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, AuthCookies.clearLogin(secureCookie)).build();
    }

    /** 로그인 세션 → 화면이 쓸 짧은 access token. 찍을 때마다 계정의 지금 상태·역할·Universe 를 읽는다. */
    @PostMapping("/api/auth/token")
    ResponseEntity<?> token(HttpServletRequest request) {
        String cookie = AuthCookies.read(request, AuthCookies.LOGIN);
        Optional<String> userId = sessions.resolve(cookie);
        Optional<String> loginSession = userId.flatMap(id -> sessions.liveSessionOf(cookie, id));
        if (loginSession.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "sign in first");
        }
        Optional<Account> account = accounts.usable(userId.get());
        if (account.isEmpty()) {
            sessions.close(cookie);
            audit.record(userId.get(), AuditEntry.Action.TOKEN_REFUSED, "session", AuthRejected.ACCOUNT_UNAVAILABLE);
            return ResponseEntity.status(HttpStatus.FORBIDDEN)
                    .header(HttpHeaders.SET_COOKIE, AuthCookies.clearLogin(secureCookie))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(new ErrorEnvelope(AuthRejected.ACCOUNT_UNAVAILABLE, "the account is not active", null, null));
        }
        // 점검 세션이 받아 가는 토큰은 그 순간의 정도를 싣는다 — 허락이 꺼졌으면 세션이 여기서 끝난다.
        Optional<UiProbeMode> marked = sessions.probeMark(cookie);
        UiProbeMode probe = null;
        if (marked.isPresent()) {
            probe = uiProbe.standing(userId.get(), marked.get());
            if (probe == UiProbeMode.OFF) {
                sessions.close(cookie);
                audit.record(userId.get(), AuditEntry.Action.LOGIN_REFUSED, UiProbeDoors.MEANS, "session-ended");
                return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                        .header(HttpHeaders.SET_COOKIE, AuthCookies.clearLogin(secureCookie))
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(new ErrorEnvelope(AuthRejected.UI_PROBE_ENDED, "the UI check session ended", null, null));
            }
        }
        AccessTokens.Minted minted = tokens.mint(account.get(), settings.quringAudience(),
                AccessTokens.QURING_CLIENT, settings.browserToken(), probe, loginSession.get());
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new AuthApi.AccessToken(minted.token(), settings.browserToken().toSeconds()));
    }

    /**
     * 사람의 입력이 있었다 — 세션을 지금 쓴 것으로 민다. 답은 화면의 시계가 다시 셀 이 세션의 쉬는 한도다. 세션이 없으면 401 이고, 같은 계정의
     * 더 새 로그인에 밀려 끝났으면 그 까닭({@code auth.signedInElsewhere})을 싣는다.
     */
    // 401 에 쿠키를 지우지 않는다 — 다른 탭이 막 새로 로그인했으면 그 쿠키를 지우게 된다(토큰 면과 같다).
    @PostMapping("/api/auth/session/extend")
    ResponseEntity<?> extendSession(HttpServletRequest request) {
        String cookie = AuthCookies.read(request, AuthCookies.LOGIN);
        Optional<Integer> idleSeconds = sessions.extend(cookie);
        if (idleSeconds.isEmpty()) {
            return sessions.pushedOut(cookie)
                    ? error(HttpStatus.UNAUTHORIZED, AuthRejected.SIGNED_IN_ELSEWHERE,
                            "a newer sign-in of this account ended this session")
                    : error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "sign in first");
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(new AuthApi.SessionExtended(idleSeconds.get()));
    }

    /** 화면의 쉬는 시계가 다 됐다 — 세션을 쉼으로 끝내고 쿠키를 지운다. 끝낼 세션이 없어도 204 다. */
    @PostMapping("/api/auth/session/expire")
    ResponseEntity<?> expireSession(HttpServletRequest request) {
        sessions.expire(AuthCookies.read(request, AuthCookies.LOGIN));
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, AuthCookies.clearLogin(secureCookie)).build();
    }

    @GetMapping("/api/auth/idp/start")
    ResponseEntity<?> idpStart(@RequestParam(value = "returnTo", required = false) String returnTo) {
        IdpLogin provider = idp.current().orElse(null);
        if (provider == null) {
            return error(HttpStatus.NOT_FOUND, AuthRejected.IDP_FAILED, "no identity provider is configured");
        }
        IdpLogin.Start start = provider.start(returnTo);
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create(start.location()))
                .header(HttpHeaders.SET_COOKIE, AuthCookies.idpState(start.stateCookie(), secureCookie, 600))
                .build();
    }

    /** IdP 가 브라우저를 돌려보내는 곳. 실패도 화면으로 돌려보낸다 — 이 주소는 사람이 보는 페이지라서. */
    @GetMapping("/api/auth/idp/callback")
    ResponseEntity<?> idpCallback(HttpServletRequest request,
                                  @RequestParam(value = "code", required = false) String code,
                                  @RequestParam(value = "state", required = false) String state) {
        IdpLogin provider = idp.latest().orElse(null);
        String stateCookie = AuthCookies.read(request, AuthCookies.IDP_STATE);
        if (provider == null) {
            return redirect("/login?error=" + AuthRejected.IDP_FAILED, null);
        }
        try {
            IdpLogin.Finished done = provider.finish(code, state, stateCookie,
                    AuthCookies.read(request, AuthCookies.LOGIN));
            return redirect(done.returnTo(), AuthCookies.login(done.sessionCookie(), secureCookie));
        } catch (AuthRejected e) {
            return redirect("/login?error=" + e.code(), null);
        }
    }

    private ResponseEntity<?> redirect(String to, String loginCookie) {
        ResponseEntity.BodyBuilder b = ResponseEntity.status(HttpStatus.FOUND).location(URI.create(to))
                .header(HttpHeaders.SET_COOKIE, AuthCookies.clearIdpState(secureCookie));
        if (loginCookie != null) {
            b.header(HttpHeaders.SET_COOKIE, loginCookie);
        }
        return b.build();
    }

    private ResponseEntity<?> step(LoginStep step, List<String> recoveryCodes) {
        String status = switch (step.kind()) {
            case SIGNED_IN -> "signedIn";
            case SECOND_FACTOR -> "secondFactor";
            case ENROLL_SECOND_FACTOR -> "enrollSecondFactor";
            case CHANGE_PASSWORD -> "changePassword";
        };
        ResponseEntity.BodyBuilder b = ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store");
        if (step.sessionCookie() != null) {
            b.header(HttpHeaders.SET_COOKIE, AuthCookies.login(step.sessionCookie(), secureCookie));
        }
        return b.body(new AuthApi.LoginStepResponse(status, step.ticket(), recoveryCodes));
    }

    @ExceptionHandler(AuthRejected.class)
    ResponseEntity<ErrorEnvelope> rejected(AuthRejected e) {
        return ResponseEntity.status(e.status()).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(e.code(), e.getMessage(), null, null));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    ResponseEntity<ErrorEnvelope> unreadable() {
        return error(HttpStatus.BAD_REQUEST, "request.invalid", "body is not valid JSON");
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
