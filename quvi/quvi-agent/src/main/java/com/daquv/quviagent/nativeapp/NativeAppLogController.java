package com.daquv.quviagent.nativeapp;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.issuer.AuthCookies;
import com.daquv.quviagent.issuer.IssuerSettings;
import com.daquv.quviagent.issuer.SiteOrigin;
import com.daquv.quviagent.ops.DesktopLogs;

/**
 * 데스크톱 앱이 자기 로그를 올리는 문. 누구 것인지는 로그인 쿠키가 정한다. 앱은 그 줄이 누구의 것인지({@code user})도 함께 적고, 쿠키의
 * 사람과 다르면 받지 않는다 — 한 PC 에서 계정을 바꾸는 사이에 앞 사람의 줄이 다음 사람의 것이 되지 않게.
 */
@RestController
class NativeAppLogController {

    static final String PATH = "/relay/app-log";
    private static final Pattern DEVICE = Pattern.compile("[\\p{L}\\p{N} ._:()-]{1,64}");

    private final LoginSessions sessions;
    private final Accounts accounts;
    private final IssuerSettings settings;
    private final DesktopLogs logs;

    NativeAppLogController(LoginSessions sessions, Accounts accounts, IssuerSettings settings, DesktopLogs logs) {
        this.sessions = sessions;
        this.accounts = accounts;
        this.settings = settings;
        this.logs = logs;
    }

    record Batch(String user, String device, List<String> lines) {
    }

    @PostMapping(path = PATH, consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> upload(@CookieValue(value = AuthCookies.LOGIN, required = false) String login,
                             @RequestHeader(value = HttpHeaders.ORIGIN, required = false) String origin,
                             @RequestBody Batch batch) {
        Optional<String> person = sessions.peek(login).filter(id -> accounts.usable(id).isPresent());
        if (person.isEmpty()) {
            return refuse(HttpStatus.UNAUTHORIZED, "auth.required", "sign in first");
        }
        if (origin != null && !SiteOrigin.same(settings, origin)) {
            return refuse(HttpStatus.FORBIDDEN, "applog.crossOrigin", "refused");
        }
        if (batch == null || batch.lines() == null || batch.device() == null || !DEVICE.matcher(batch.device()).matches()) {
            return refuse(HttpStatus.BAD_REQUEST, "request.invalid", "device and lines are required");
        }
        if (!person.get().equals(batch.user())) {
            return refuse(HttpStatus.CONFLICT, "applog.otherPerson", "these lines are another person's");
        }
        return ResponseEntity.ok(Map.of("accepted", logs.ingest(person.get(), batch.device(), batch.lines())));
    }

    private static ResponseEntity<ErrorEnvelope> refuse(HttpStatus status, String code, String message) {
        return ResponseEntity.status(status).body(new ErrorEnvelope(code, message, null, null));
    }
}
