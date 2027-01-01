package com.daquv.quviagent.issuer;

import java.time.LocalDateTime;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.contract.PhoneApi;
import com.daquv.quviagent.push.PhoneStore;

import jakarta.servlet.http.HttpServletRequest;

/**
 * 휴대폰 앱이 알림을 받는 연결의 열쇠를 제 로그인으로 맡기는 문. 접근 토큰이 아니라 로그인 쿠키로만 연다 — 열쇠는 그 로그인과 함께 거둔다.
 * 쉬는 시계는 밀지 않는다: 앱이 앞에 올 때마다 스스로 부른다.
 */
@RestController
class PhoneController {

    private static final String ANDROID = "android";
    // header 하나에 그대로 실린다.
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9_-]{" + PhoneStore.KEY_MIN + "," + PhoneStore.KEY_MAX + "}");

    private final LoginSessions sessions;
    private final IssuerSettings settings;
    private final PhoneStore store;

    PhoneController(LoginSessions sessions, IssuerSettings settings, PhoneStore store) {
        this.sessions = sessions;
        this.settings = settings;
        this.store = store;
    }

    @PostMapping(path = "/api/auth/phone", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> register(HttpServletRequest request,
                               @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                               @RequestBody PhoneApi.Registration body) {
        if (origin != null && !SiteOrigin.same(settings, origin)) {
            return error(HttpStatus.FORBIDDEN, "phone.crossOrigin", "refused");
        }
        String cookie = AuthCookies.read(request, AuthCookies.LOGIN);
        Optional<String> person = sessions.peek(cookie);
        LocalDateTime passwordChangedAt = person.map(store::passwordChangedAt).orElse(null);
        Optional<String> login = person.flatMap(id -> sessions.liveSessionOf(cookie, id));
        if (login.isEmpty()) {
            return signedOut();
        }
        if (body == null || !ANDROID.equals(body.platform()) || body.key() == null || !KEY.matcher(body.key()).matches()
                || body.canShow() == null) {
            return error(HttpStatus.BAD_REQUEST, "phone.invalid", "platform is android; key and canShow are required");
        }
        store.register(person.get(), login.get(), body.platform(), body.key(), body.name(), body.canShow(),
                passwordChangedAt);
        return ResponseEntity.ok(new PhoneApi.Registered(true, person.get()));
    }

    private static ResponseEntity<ErrorEnvelope> signedOut() {
        return error(HttpStatus.UNAUTHORIZED, "auth.required", "sign in first");
    }

    private static ResponseEntity<ErrorEnvelope> error(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON)
                .body(new ErrorEnvelope(code, message, null, null));
    }
}
