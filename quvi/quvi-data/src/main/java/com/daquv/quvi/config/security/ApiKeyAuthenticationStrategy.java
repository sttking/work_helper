package com.daquv.quvi.config.security;

import com.daquv.quvi.entity.ApiKey;
import com.daquv.quvi.service.auth.ApiKeyGuard;
import com.daquv.quvi.service.mcp.server.McpServer;
import jakarta.servlet.http.HttpServletRequest;
import com.daquv.quvi.service.user.DelegatedActor;
import com.daquv.quvi.service.user.UserRoleService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.core.Authentication;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * REST API key 인증 전략.
 *
 * <p>REST 시스템 갈래 — "API key + X-Quvi-User-Id impersonation" 채널 검증 contract:
 * <ul>
 *   <li>키는 단일 종류 (USER / SERVICE 분류 없음)
 *   <li>키 자체에 user binding 없음 — 매 호출마다 X-Quvi-User-Id 헤더가 가장 대상 user 명시
 *   <li>키 검증은 {@link ApiKeyGuard} 몫이고, 통과한 뒤에 {@code X-Quvi-User-Id} 를 해석한다
 *   <li>배포 기본 Universe 가 있는 배포에서 actingUserId 가 DB 미존재면 역할 없는 가상 User (의도된 비대칭)
 * </ul>
 */
@Slf4j
@Component
@Order(1)
public class ApiKeyAuthenticationStrategy implements AuthenticationStrategy {

    private static final String HEADER_AUTHORIZATION = "Authorization";
    private static final String BEARER_PREFIX = "Bearer ";
    private static final String HEADER_ACTING_USER = "X-Quvi-User-Id";

    private final ApiKeyGuard apiKeyGuard;
    private final UserRoleService userRoleService;
    private final ConsoleHopKey consoleHopKey;

    public ApiKeyAuthenticationStrategy(ApiKeyGuard apiKeyGuard,
                                        UserRoleService userRoleService,
                                        ConsoleHopKey consoleHopKey) {
        this.apiKeyGuard = apiKeyGuard;
        this.userRoleService = userRoleService;
        this.consoleHopKey = consoleHopKey;
    }

    @Override
    public Authentication authenticate(HttpServletRequest request) {
        // MCP 는 어느 경로도 위임 헤더(키 + X-Quvi-User-Id)로 신원을 세우지 않는다 — 사람이 직접 동의한 access token 만 받는다.
        // 여기서 성공하면 위임 헤더가 신원이 되어 버린다.
        // context-path 무관 매처 사용 — getRequestURI 는 /v3 등 context-path 를 포함해 프로덕션에서 깨진다.
        if (McpServer.ENDPOINT_MATCHER.matches(request)) {
            return null;
        }
        String token = extractBearerToken(request);
        if (token == null) {
            return null;
        }

        // JWT 토큰은 `.`이 2개 포함 → skip
        if (token.chars().filter(c -> c == '.').count() == 2) {
            return null;
        }

        if (ConsoleHopKey.LOG_PUSH_MATCHER.matches(request) && !consoleHopKey.accepts(token)) {
            log.warn("API key 인증 실패: 로그 push 는 web_quvi 의 key 만 받는다");
            return null;
        }

        Optional<ApiKey> apiKeyOpt = apiKeyGuard.verify(token);
        if (apiKeyOpt.isEmpty()) {
            return null;
        }
        ApiKey apiKey = apiKeyOpt.get();

        String actingUserId = request.getHeader(HEADER_ACTING_USER);
        if (actingUserId == null || actingUserId.isBlank()) {
            log.warn("API key 인증 실패: X-Quvi-User-Id 헤더 없음 (keyName={})", apiKey.getKeyName());
            return null;
        }

        DelegatedActor actor = userRoleService.actorFor(actingUserId);
        if (!actor.stands()) {
            log.warn("API key 인증 실패: {} (userId={})", actor.refusalReason(), actingUserId);
            return null;
        }
        QuviUserDetails userDetails = actor.details();

        log.debug("API Key 인증 성공: userId={}, keyName={}", userDetails.getUserId(), apiKey.getKeyName());

        return new ApiKeyAuthenticationToken(userDetails);
    }

    private String extractBearerToken(HttpServletRequest request) {
        String authHeader = request.getHeader(HEADER_AUTHORIZATION);
        if (authHeader != null && authHeader.startsWith(BEARER_PREFIX)) {
            return authHeader.substring(BEARER_PREFIX.length());
        }
        return null;
    }
}
