package com.daquv.quviagent.issuer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import com.daquv.quviagent.account.AccountAudit;
import com.daquv.quviagent.account.AuthRejected;
import com.daquv.quviagent.account.LoginSessions;
import com.daquv.quviagent.account.UiProbe;
import com.daquv.quviagent.account.UiProbeMode;
import com.daquv.quviagent.contract.ErrorEnvelope;
import com.daquv.quviagent.relay.AuditEntry;
import com.daquv.quviagent.support.JsonMappers;
import com.daquv.quviagent.support.RoutedPath;
import com.fasterxml.jackson.databind.JsonNode;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;

/**
 * 화면 점검 세션이 쓰지 못하게 하는 서버의 문지기 — {@code /api/**} 의 모든 요청 앞에서 선다.
 *
 * <p>invariant: 읽기 전용인 점검 세션(쿠키의 표시나 access token 의 {@code quvi_ui_probe})은 GET·HEAD·OPTIONS 와 {@link
 * #SAFE_POSTS} 밖의 요청이 핸들러에 닿지 못한다 — 목록에 없는 쓰기는 새로 생겨도 기본이 거절이다. 점검 세션은 로그인 문({@code
 * /api/auth/**} 중 아래 허용 밖, {@code /api/oauth/**} 의 동의 승인, 데스크톱 앱에 로그인을 넘기는 code)도 열지 못해 표시를 벗는 새 세션을 만들 수 없다. 허락이 꺼졌거나 계정을 쓸 수 없으면 그 세션은
 * 이 요청에서 끝난다. 정도는 요청마다 계정에서 다시 읽는다({@link UiProbe#standing}) — 토큰이나 쿠키에 적힌 값은 올라가는 근거가
 * 아니라 내려가는 방향의 상한이다.
 *
 * <p>트랩: 쓰기는 모두 POST 이고 읽기는 GET 이지만 quring 은 읽기에도 POST 를 쓴다. 그런 POST 는 여기 목록에 올려야 점검
 * 세션이 쓸 수 있다 — 올리지 않은 읽기는 거절될 뿐 새는 것이 아니다. 실시간 연결은 SSE(GET)뿐이라 별도 처리가 없다.
 */
@Slf4j
class UiProbeGate extends OncePerRequestFilter {

    private static final Set<String> READS = Set.of("GET", "HEAD", "OPTIONS");

    /** 점검 세션이 부를 수 있는 POST — 읽기와 같은 것(토큰 받기)과 세션 자신을 닫거나 미는 것뿐이다. */
    static final Set<String> SAFE_POSTS = Set.of("/api/auth/token", "/api/auth/logout", "/api/auth/session/extend",
            "/api/auth/session/expire");

    /** {@code /api/auth/} 아래에서 점검 세션이 닿을 수 있는 읽기 — 나머지(로그인·가입·IdP)는 새 세션을 여는 길이다. 자기 계정은 화면이
     * 무엇을 보일지 정하는 값이라 연다. */
    private static final Set<String> SAFE_AUTH_READS = Set.of("/api/auth/options", AccountController.PATH);

    private final QuringIdentityVerifier identity;
    private final LoginSessions sessions;
    private final UiProbe probe;
    private final AccountAudit audit;
    private final boolean secureCookie;

    UiProbeGate(QuringIdentityVerifier identity, LoginSessions sessions, UiProbe probe, AccountAudit audit,
                boolean secureCookie) {
        this.identity = identity;
        this.sessions = sessions;
        this.probe = probe;
        this.audit = audit;
        this.secureCookie = secureCookie;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !RoutedPath.of(request).startsWith("/api/") && !RoutedPath.byContainer(request).startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String path = RoutedPath.of(request);
        String authorization = request.getHeader(HttpHeaders.AUTHORIZATION);
        String cookie = AuthCookies.read(request, AuthCookies.LOGIN);

        UiProbeMode standing = null;
        String userId = null;
        Optional<JsonNode> tokenClaims = probeClaims(authorization);
        if (tokenClaims.isPresent()) {
            userId = tokenClaims.get().path("sub").asText(null);
            UiProbeMode marked = UiProbeMode.parse(tokenClaims.get().path(AccessTokens.UI_PROBE_CLAIM).asText(null))
                    .orElse(UiProbeMode.OFF);
            standing = userId == null || marked == UiProbeMode.OFF ? UiProbeMode.OFF : probe.standing(userId, marked);
        }
        Optional<UiProbeMode> cookieMark = sessions.probeMark(cookie);
        if (cookieMark.isPresent()) {
            String cookieUser = sessions.resolve(cookie).orElse(null);
            // 죽은 세션이면 표시만으로 가장 좁은 쪽(읽기 전용)으로 본다 — 컨트롤러가 알아서 401 을 답한다.
            UiProbeMode now = cookieUser == null ? UiProbeMode.READ_ONLY : probe.standing(cookieUser, cookieMark.get());
            standing = narrower(standing, now);
            userId = userId != null ? userId : cookieUser;
        }
        if (standing == null) {
            chain.doFilter(request, response);
            return;
        }
        if (standing == UiProbeMode.OFF) {
            if (cookieMark.isPresent()) {
                sessions.close(cookie);
            }
            audit.record(userId, AuditEntry.Action.LOGIN_REFUSED, UiProbeDoors.MEANS, "session-ended");
            log.warn("UI check session ended: the account is no longer allowed");
            reject(response, HttpStatus.UNAUTHORIZED, AuthRejected.UI_PROBE_ENDED, "the UI check session ended",
                    cookieMark.isPresent());
            return;
        }
        if (refuses(request, path, standing)) {
            audit.record(userId, AuditEntry.Action.PERMISSION_REFUSED, UiProbeDoors.MEANS, "read-only-session");
            log.warn("UI check session request refused: {} {}", request.getMethod(), request.getRequestURI());
            reject(response, HttpStatus.FORBIDDEN, AuthRejected.UI_PROBE_READ_ONLY,
                    "a UI check session cannot change anything", false);
            return;
        }
        chain.doFilter(request, response);
    }

    // 읽기 전용이면 읽기와 허용 POST 만, 전체여도 점검 세션이 새 로그인을 열 수는 없다.
    private static boolean refuses(HttpServletRequest request, String path, UiProbeMode standing) {
        // 빗금을 겹치거나 점 조각을 넣은 주소는 두 읽기가 갈린다 — 어느 문인지 정할 수 없으니 닫는다. 화면은 그런 주소를 부르지 않는다.
        if (!path.equals(RoutedPath.byContainer(request))) {
            return true;
        }
        // /api/oauth/ 는 동의 승인이 표시 없는 토큰(다른 client 의 것)을 만드는 길이라 전체여도 닫는다.
        // 데스크톱 앱의 code 도 같다 — 앱이 그것을 표시 없는 로그인 세션으로 바꾼다.
        boolean authDoor = path.startsWith("/api/oauth/")
                || path.startsWith("/api/native/")
                || path.startsWith("/api/auth/") && !SAFE_POSTS.contains(path) && !SAFE_AUTH_READS.contains(path);
        if (authDoor) {
            return true;
        }
        if (standing == UiProbeMode.FULL) {
            return false;
        }
        String method = request.getMethod().toUpperCase(Locale.ROOT);
        if ("websocket".equalsIgnoreCase(request.getHeader("Upgrade"))) {
            return true;
        }
        return !(READS.contains(method) || ("POST".equals(method) && SAFE_POSTS.contains(path)));
    }

    private static UiProbeMode narrower(UiProbeMode a, UiProbeMode b) {
        if (a == null) {
            return b;
        }
        return a == UiProbeMode.OFF || b == UiProbeMode.OFF ? UiProbeMode.OFF
                : a == UiProbeMode.READ_ONLY || b == UiProbeMode.READ_ONLY ? UiProbeMode.READ_ONLY : UiProbeMode.FULL;
    }

    // 서명을 확인하기 전에 표시 claim 이 이름으로라도 있는지 먼저 본다 — 점검이 아닌 요청이 토큰 검증을 치르지 않게(컨트롤러가
    // 어차피 한 번 친다). 표시가 없는 서명된 토큰은 점검 세션이 아니다: 서명을 깨지 않고는 표시를 뗄 수 없다.
    private Optional<JsonNode> probeClaims(String authorization) {
        if (authorization == null || !authorization.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return Optional.empty();
        }
        String[] parts = authorization.substring(7).strip().split("\\.", -1);
        if (parts.length != 3) {
            return Optional.empty();
        }
        try {
            String payload = new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8);
            if (!payload.contains(AccessTokens.UI_PROBE_CLAIM)) {
                return Optional.empty();
            }
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        return identity.accessClaims(authorization.substring(7).strip())
                .filter(c -> c.has(AccessTokens.UI_PROBE_CLAIM));
    }

    private void reject(HttpServletResponse response, HttpStatus status, String code, String message,
                        boolean clearCookie) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        if (clearCookie) {
            response.addHeader(HttpHeaders.SET_COOKIE, AuthCookies.clearLogin(secureCookie));
        }
        response.getWriter().write(JsonMappers.DEFAULT.writeValueAsString(new ErrorEnvelope(code, message, null, null)));
    }
}
