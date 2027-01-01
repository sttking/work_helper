package com.daquv.quviagent.issuer;

import java.util.Optional;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.NativeApi.LoginCode;
import com.daquv.quviagent.contract.NativeApi.LoginCodeRequest;
import com.daquv.quviagent.contract.NativeApi.SessionOpened;
import com.daquv.quviagent.contract.NativeApi.SessionRequest;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 데스크톱 앱 로그인 넘김의 두 문 — 브라우저에서 로그인한 사람이 code 를 받는 {@code POST /api/native/login-code}(로그인 세션 쿠키), 앱이 그 code 로
 * 세션을 받는 {@code POST /native/session}(code 와 verifier 가 곧 자격이다).
 *
 * <p>계약: code 는 로그인 세션 쿠키로만 받는다 — access token 은 바깥 클라이언트도 받으니, 그 토큰만으로 로그인 세션을 얻지 못하게 Bearer 를
 * 보지 않는다.
 *
 * <p>계약: 세션 쿠키는 응답의 {@code Set-Cookie} 로만 간다. {@code /native/session} 은 다른 사이트의 페이지가 부르지 못한다 — 남이 받은
 * code 로 이 브라우저를 그 사람 계정에 로그인시키는 일을 막는다.
 */
@RestController
class NativeLoginController {

    private final LoginSessions sessions;
    private final Accounts accounts;
    private final NativeLogin login;
    private final IssuerSettings settings;
    private final boolean secureCookie;

    NativeLoginController(LoginSessions sessions, Accounts accounts, NativeLogin login, IssuerSettings settings,
                          @Value("${quvi.agent.login.secure-cookie:true}") boolean secureCookie) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.login = login;
        this.settings = settings;
        this.secureCookie = secureCookie;
    }

    @PostMapping(path = "/api/native/login-code", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> code(HttpServletRequest request, @RequestBody LoginCodeRequest body) {
        Optional<String> person = sessions.resolve(AuthCookies.read(request, AuthCookies.LOGIN))
                .filter(id -> accounts.usable(id).isPresent());
        if (person.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "sign in first");
        }
        if (body == null || !NativeLogin.isChallenge(body.challenge())) {
            return error(HttpStatus.BAD_REQUEST, "native.challengeInvalid", "the app's challenge is not valid");
        }
        // code 는 이 로그인 세션에 묶인다 — 세션이 끝나면 code 도 쓸 수 없다.
        Optional<String> session = sessions.liveSessionOf(AuthCookies.read(request, AuthCookies.LOGIN), person.get());
        if (session.isEmpty()) {
            return error(HttpStatus.UNAUTHORIZED, AuthRejected.NOT_SIGNED_IN, "sign in first");
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("Referrer-Policy", "no-referrer")
                .body(new LoginCode(login.mint(person.get(), session.get(), body.challenge())));
    }

    @PostMapping(path = "/native/session", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> session(@RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                              @RequestBody SessionRequest body) {
        String code = body == null ? null : body.code();
        if (origin != null && !SiteOrigin.same(settings, origin)) {
            login.refuseCrossOrigin(code);
            return error(HttpStatus.FORBIDDEN, "native.crossOrigin", "refused");
        }
        Optional<String> cookie = login.redeem(code, body == null ? null : body.verifier());
        if (cookie.isEmpty()) {
            return error(HttpStatus.BAD_REQUEST, "native.codeRefused", "the code was not accepted");
        }
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.SET_COOKIE, AuthCookies.login(cookie.get(), secureCookie))
                .body(new SessionOpened(true));
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
