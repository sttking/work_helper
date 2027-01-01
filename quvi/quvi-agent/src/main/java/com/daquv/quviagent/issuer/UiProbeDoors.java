package com.daquv.quviagent.issuer;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Condition;
import org.springframework.context.annotation.ConditionContext;
import org.springframework.context.annotation.Conditional;
import org.springframework.core.type.AnnotatedTypeMetadata;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.account.UiProbe;
import com.daquv.quviagent.account.UiProbeMode;
import com.daquv.quviagent.relay.AuditEntry;
import com.fasterxml.jackson.annotation.JsonInclude;

import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;

/**
 * 화면 자동 점검만 로그인 화면 없이 들어오는 두 문 — {@code GET /ui-probe-entry?user=계정}(그 계정의 로그인 세션을 열고 쿠키를
 * 건넨다)과 {@code GET /ui-probe-accounts}(그 문이 들일 계정만 알린다). 열쇠는 {@value #KEY_HEADER} header 로만 받는다.
 *
 * <p>계약: 문은 {@code quvi.ui-probe.token} 이 비어 있지 않게 설정된 프로세스에만 있다 — 사내 공유 시험 서버만 주고 고객 배포는
 * 비워 두므로 문이 없다(404). 열쇠가 맞아도 그 계정에 Access Admin 이 허락한 만큼만 선다. 거절은 늘 같은 답이다 — 진입은
 * {@code /login} 으로의 이동이고 쿠키가 없다(받는 쪽이 이것을 "열쇠 또는 계정 거절"로 읽는다). 열쇠·쿠키 값은 로그·감사에 싣지 않는다.
 */
@Slf4j
@RestController
@Conditional(UiProbeDoors.Configured.class)
class UiProbeDoors {

    /** Audit Log 의 로그인 수단. */
    static final String MEANS = "ui-probe";
    static final String KEY_HEADER = "X-UI-Probe-Token";

    // @ConditionalOnProperty 는 빈 값도 "있음"으로 보고, SpEL 에 값을 끼우면 따옴표가 든 열쇠가 식을 깬다 — 풀린 값이 비어 있지
    // 않은지를 직접 본다. 로그인을 세우는 발급자가 없는 배포에도 문은 없다.
    static final class Configured implements Condition {
        @Override
        public boolean matches(ConditionContext context, AnnotatedTypeMetadata metadata) {
            String key = context.getEnvironment().getProperty("quvi.ui-probe.token");
            String issuer = context.getEnvironment().getProperty("quvi.agent.issuer.url");
            return key != null && !key.isBlank() && issuer != null && !issuer.isBlank();
        }
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Listing(int count, List<Row> accounts) {
    }

    @JsonInclude(JsonInclude.Include.ALWAYS)
    record Row(String user, UiProbeMode mode, Long universeId, String universeName, List<String> roles) {
    }

    private final String key;
    private final UiProbe probe;
    private final LoginSessions sessions;
    private final AccountAudit audit;
    private final boolean secureCookie;

    UiProbeDoors(@Value("${quvi.ui-probe.token}") String key, UiProbe probe, LoginSessions sessions,
                 AccountAudit audit, @Value("${quvi.agent.login.secure-cookie:true}") boolean secureCookie) {
        this.key = key;
        this.probe = probe;
        this.sessions = sessions;
        this.audit = audit;
        this.secureCookie = secureCookie;
    }

    @GetMapping("/ui-probe-accounts")
    ResponseEntity<Listing> accounts(@RequestHeader(name = KEY_HEADER, required = false) String given) {
        if (!keyMatches(given)) {
            return ResponseEntity.notFound().build();
        }
        List<Row> rows;
        try {
            // quring에는 Universe 이름을 가진 곳이 없다 — 이름은 늘 비어 있고 받는 쪽이 id 만 쓴다.
            rows = probe.candidates().stream()
                    .map(r -> new Row(r.user(), r.mode(), r.universeId(), null, r.roles())).toList();
        } catch (RuntimeException e) {
            // 열쇠는 맞다 — 빈 목록이 아니라 실패로 알린다(없는 계정과 같은 답이 되지 않게).
            log.warn("UI check account list failed: {}", e.getClass().getSimpleName());
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).build();
        }
        log.info("UI check account list answered (count={})", rows.size());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON)
                .body(new Listing(rows.size(), rows));
    }

    @GetMapping("/ui-probe-entry")
    ResponseEntity<Void> enter(@RequestParam(value = "user", required = false) String user,
                               @RequestHeader(name = KEY_HEADER, required = false) String given,
                               HttpServletRequest request) {
        String userId = user == null ? "" : user.strip();
        if (userId.isEmpty()) {
            return refused();
        }
        if (!keyMatches(given)) {
            // 열쇠가 틀린 요청에는 계정이 있는지조차 알려 주지 않는다 — 답은 같고 기록은 안에만 남는다. 계정은 조회하지 않는다.
            audit.record(userId, AuditEntry.Action.LOGIN_REFUSED, MEANS, "wrong-key");
            log.warn("UI check entry refused: wrong or missing key");
            return refused();
        }
        String current = AuthCookies.read(request, AuthCookies.LOGIN);
        if (sessions.probeMark(current).isPresent()) {
            // 표시 없는 세션을 만드는 길이 되므로 점검 세션에서는 다시 서지 못한다.
            audit.record(userId, AuditEntry.Action.LOGIN_REFUSED, MEANS, "from-probe-session");
            log.warn("UI check entry refused: a UI check session cannot start another");
            return refused();
        }
        UiProbe.Entry entry = probe.enter(userId);
        if (entry.refusal() != null) {
            audit.record(userId, AuditEntry.Action.LOGIN_REFUSED, MEANS, entry.refusal().code());
            log.warn("UI check entry refused: {}", entry.refusal().code());
            return refused();
        }
        String cookie = sessions.open(userId, entry.mode(), current);
        audit.record(userId, AuditEntry.Action.LOGIN, MEANS, entry.mode().name());
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create("/"))
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header(HttpHeaders.SET_COOKIE, AuthCookies.login(cookie, secureCookie)).build();
    }

    private static ResponseEntity<Void> refused() {
        return ResponseEntity.status(HttpStatus.FOUND).location(URI.create("/login"))
                .header(HttpHeaders.CACHE_CONTROL, "no-store").build();
    }

    // 상수 시간 비교 — 두 문이 같은 열쇠를 같은 방식으로 잰다.
    private boolean keyMatches(String given) {
        return given != null
                && MessageDigest.isEqual(given.getBytes(StandardCharsets.UTF_8), key.getBytes(StandardCharsets.UTF_8));
    }
}
