package com.daquv.quvi.config.filter;

import com.daquv.quvi.config.security.ApiKeyAuthenticationToken;
import com.daquv.quvi.config.security.CorsProperties;
import com.daquv.quvi.config.security.McpOAuthAuthenticationStrategy;
import com.daquv.quvi.config.security.SessionAuthenticationStrategy;
import com.daquv.quvi.exception.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;

/**
 * session cookie 로 인증된 쓰기 요청은 허용된 출처(CORS 허용 목록 · 자기 자신)에서 온 것만 받는다.
 *
 * <p>why: quvi-data 는 CSRF token 을 쓰지 않는다 — 호출자 대부분이 token 을 받아 둘 수 없는 API client 다. 그런데
 * CORS 가 credential 을 허용하므로 허용 출처의 브라우저 화면이 quvi session 을 쥘 수 있고, 그 session 에
 * 남은 방어는 SameSite=Lax 뿐이다. Lax 는 같은 사이트(형제 sub-domain)의 POST 에 cookie 를 싣고, body 없는
 * {@code POST /{id}/delete} 는 CORS preflight 도 타지 않는다. 브라우저가 보낸 쓰기에는 언제나 Origin 이 붙으므로
 * 그 값을 허용 목록과 맞춘다.
 *
 * <p>계약: Origin 이 없는 요청(server 간 호출·CLI)과 API key·MCP access token 으로 신원이 선 요청은 판정하지 않는다.
 * 자리는 security chain 안 Audit Log 입구 뒤다 — 막힌 쓰기도 Audit Log 에 남는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class SessionWriteOriginFilter extends OncePerRequestFilter {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final CorsProperties corsProperties;
    private final ObjectMapper objectMapper;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin != null && isSessionWrite(request) && !isAllowed(origin, request)) {
            log.warn("session 쓰기 거절 — 허용되지 않은 출처: origin={} {} {}", origin, request.getMethod(), request.getRequestURI());
            response.setStatus(HttpServletResponse.SC_FORBIDDEN);
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding(StandardCharsets.UTF_8.name());
            response.getWriter().write(objectMapper.writeValueAsString(
                    GlobalExceptionHandler.body(HttpStatus.FORBIDDEN, "접근 권한이 없습니다.")));
            return;
        }
        filterChain.doFilter(request, response);
    }

    private static boolean isSessionWrite(HttpServletRequest request) {
        if (SAFE_METHODS.contains(request.getMethod()) || authenticatedByCredential(request)) {
            return false;
        }
        HttpSession session = request.getSession(false);
        return session != null && session.getAttribute(SessionAuthenticationStrategy.SESSION_USER_ATTRIBUTE) != null;
    }

    // Authorization header 가 실렸다는 것만으로 비켜 주면 안 된다 — key 로 서지 못한 header(Basic·Negotiate·틀린 bearer)를 든
    // 요청은 session cookie 로 떨어져 cookie 로 선 쓰기가 된다. 실제로 key·token 이 신원을 세운 요청만 비켜 준다.
    private static boolean authenticatedByCredential(HttpServletRequest request) {
        return SecurityContextHolder.getContext().getAuthentication() instanceof ApiKeyAuthenticationToken
                || request.getAttribute(McpOAuthAuthenticationStrategy.ATTR_TOKEN_IDENTITY) != null;
    }

    private boolean isAllowed(String origin, HttpServletRequest request) {
        return corsProperties.getAllowedOrigins().contains(origin) || origin.equals(selfOrigin(request));
    }

    private static String selfOrigin(HttpServletRequest request) {
        String scheme = request.getScheme();
        int port = request.getServerPort();
        boolean defaultPort = ("http".equals(scheme) && port == 80) || ("https".equals(scheme) && port == 443);
        return scheme + "://" + request.getServerName() + (defaultPort ? "" : ":" + port);
    }
}
