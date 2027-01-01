package com.daquv.quvi.config.security;

import com.daquv.quvi.controller.DownloadLinkController;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.service.audit.AuditOrigin;
import com.daquv.quvi.service.auth.SystemExpiry;
import com.daquv.quvi.service.sql.access.AttributeMappingService;
import com.daquv.quvi.service.user.DeletedUserIdService;
import com.daquv.quvi.service.user.UserRoleService;
import com.daquv.quvi.service.universe.UniverseAssignmentService;
import com.daquv.quvi.service.sql.access.RequestAttributeContext;
import com.daquv.quvi.service.sql.access.RequestAttributeWire;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.mcp.server.McpServer;
import com.daquv.quvi.service.mcp.server.McpSession;
import com.daquv.quvi.service.mcp.server.McpSessionStore;
import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpExternalIssuer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthTokens;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.annotation.Order;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * MCP 정방향 호출의 OAuth access token 인증 — 사람이 동의해 client 에 내준 token 으로 신원을 세운다.
 *
 * <p>{@code Authorization: Bearer qvo.…} 이 실린 MCP 요청만 맡는다(결과 파일 링크 {@code /files/**} 는 신뢰하는 발급자의 token 만). token 이 틀리면 신원을 세우지 않고 요청에
 * {@link #ATTR_INVALID_TOKEN} 을 표시한다 — 컨트롤러는 그것을 보고 {@code invalid_token} 401 을 낸다. 그리고 그 요청은 다른
 * 전략도 신원을 세우지 못한다: session 전략은 token 이 실린 요청을 건너뛰고, API key 전략은 MCP 경로를 건너뛴다. 틀린 token
 * 이 session id 덕에 통과하면 만료·회수가 그 session 이 끝날 때까지 먹히지 않는다.
 *
 * <p>session 이 함께 오면 token 의 사람과 session 에 pin 된 사람이 같아야 한다.
 *
 * <p>권한 속성은 token 이 든 것으로 갈아 끼운다 — 동의할 때 그 사람에게 실려 있던 값이다. client 가 보낸
 * {@code X-Quvi-User-Attributes} 헤더는 버린다: 그 헤더는 사람을 확인한 앞단(API key)만 실을 수 있는 값이라, MCP client 가
 * 적은 값을 믿으면 자기 Access Rule 을 고른다.
 */
@Slf4j
@Component
@Order(-1)
@ConditionalOnProperty(name = McpServer.PROPERTY_ENABLED, havingValue = "true")
@RequiredArgsConstructor
public class McpOAuthAuthenticationStrategy implements AuthenticationStrategy {

    public static final String ATTR_INVALID_TOKEN = McpOAuthAuthenticationStrategy.class.getName() + ".invalid";
    /** token(QUVI 발급이든 외부 발급자든)이 신원을 세운 요청의 표시 — initialize 가 이 표시로 token 경로를 고른다. */
    public static final String ATTR_TOKEN_IDENTITY = McpOAuthAuthenticationStrategy.class.getName() + ".identity";
    /** quvi-data 자신(chat 의 Orchestrator)이 낸 token 으로 선 요청의 표시 — 그 조회는 chat 대화가 들고 있다. */
    public static final String ATTR_FIRST_PARTY = McpOAuthAuthenticationStrategy.class.getName() + ".firstParty";
    /**
     * token 은 읽혀 사람을 댔는데 그 사람이 지금 들어올 수 없는(없거나 만료·회수됐거나 배포의 사용 기한이 지난) 요청에 그 사람의
     * id 를 싣는다 — 문이 막힌 login 을 그 사람 이름으로 남기게 한다(AR-I4a).
     */
    public static final String ATTR_REFUSED_USER = McpOAuthAuthenticationStrategy.class.getName() + ".refusedUser";

    private final McpOAuthServer server;
    private final McpExternalIssuer externalIssuer;
    private final McpSessionStore sessionStore;
    private final UserRoleService userRoleService;
    private final DeletedUserIdService deletedUserIds;
    private final AttributeMappingService attributeMappingService;
    private final SystemExpiry systemExpiry;
    private final ObjectProvider<UniverseAssignmentService> universeAssignment;
    @Override
    public Authentication authenticate(HttpServletRequest request) {
        String token = McpServer.bearerOf(request);
        boolean ours = McpOAuthTokens.looksLikeOurs(token);
        boolean external = !ours && externalIssuer.enabled() && McpExternalIssuer.looksLikeJwt(token);
        if (!ours && !external) {
            return null;
        }
        McpSurface surface = McpServer.surfaceOf(request).orElse(null);
        if (surface == null && external && DownloadLinkController.PATH_MATCHER.matches(request)) {
            // 결과 파일 링크는 MCP 경로가 아니지만 앞단(web_quvi)이 없는 배포에서 신뢰하는 발급자의 token 이 그 사람을 세운다 — 데이터 표면의
            // audience 로 잰다. QUVI 자신이 낸 token 은 이 경로를 열지 못한다.
            surface = McpSurface.DATA;
        }
        if (surface == null) {
            return null;
        }
        String userId;
        String attributes;
        // 외부 발급자 경로는 처음 읽은 그 사람을 끝까지 쓴다 — 조건 배정이 그 사람을 바꿨을 때만 다시 읽는다.
        // 이 필터는 tools/call 마다 돌고, 한 번 읽을 때마다 사람과 역할을 따로 조회한다.
        Authentication known = null;
        boolean stale = true;
        if (ours) {
            McpOAuthServer.Access access = server.verifyAccess(token, surface).orElse(null);
            if (access == null) {
                request.setAttribute(ATTR_INVALID_TOKEN, Boolean.TRUE);
                return null;
            }
            userId = access.userId();
            attributes = access.attributes();
            AuditOrigin.markToken(request, access.tokenId(), null);
            if (access.firstParty()) {
                request.setAttribute(ATTR_FIRST_PARTY, Boolean.TRUE);
            } else if (refusedBySystemExpiry(request, userId, surface)) {
                return null;
            }
        } else {
            // 외부 발급자의 token — 사용자 표면에서만 서고, audience 는 그 표면의 주소여야 한다.
            McpExternalIssuer.Access access = externalIssuer.verify(token, surface).orElse(null);
            if (access == null) {
                request.setAttribute(ATTR_INVALID_TOKEN, Boolean.TRUE);
                return null;
            }
            userId = access.userId();
            attributes = access.attributes();
            AuditOrigin.markToken(request, access.tokenId(), access.actingClient());
            if (refusedBySystemExpiry(request, userId, surface)) {
                return null;
            }
            known = userRoleService.authenticationOf(userId).orElse(null);
            stale = false;
        }
        RequestAttributes requestAttributes = RequestAttributes.of(attributeMappingService.applyNames(
                RequestAttributeWire.decodeRaw(attributes)));
        RequestAttributeContext.set(requestAttributes);
        if (external && known != null) {
            // 외부 발급자가 서명한 token 이 사람과 속성을 함께 세웠다 — Universe 배정을 이 호출에서도 한다. idempotent 라 달라진 것이
            // 없으면 쓰지 않는다. 역할은 여기서 맞추지 않는다: token 은 계정이 지닌 속성만 싣고 로그인의 클레임을 다 싣지 않아, 이것으로
            // 맞추면 발급자의 로그인이 준 IdP 역할을 거둔다.
            try {
                stale |= universeAssignment.getObject().reassign(userId, requestAttributes) != null;
            } catch (RuntimeException e) {
                // 조건 배정이 거절돼도(대상 Universe 가 지워지는 중·비활성 소스) 사람은 선 자리에 그대로 두고 호출을 잇는다 —
                // 운영자 쪽에만 알린다(UNI-A4, UNI-C9). 로그인·앞단 인증 입구와 같다. 던지면 이 입구는 매 호출 인증하므로 그 소스가
                // 돌아올 때까지 모든 호출이 실패하고, 본 적 없는 Universe 의 id 가 사람에게 보인다.
                log.warn("MCP 조건 배정 거절 — 선 자리에 그대로 둔다 (userId={}): {}", userId, e.getMessage());
            }
        }
        McpSession session = sessionOf(request);
        Authentication current = stale ? userRoleService.authenticationOf(userId).orElse(null) : known;
        // initialize 는 계정의 저장된 id 를 pin 한다. 외부 발급자의 claim 을 그대로 대면 대소문자를 가리지 않는 DBMS 에서
        // 같은 계정을 찾은 같은 사람이 다른 사람이 되어 매 호출 401 을 받는다 — token 이 찾은 계정의 id 로 잰다.
        String person = current != null ? current.getName() : userId;
        if (session != null && session.getUserId() != null && !session.getUserId().equals(person)) {
            log.warn("MCP forward: token 의 사람이 session 의 사람과 다르다 — 신원 미부여 (surface={})", surface);
            request.setAttribute(ATTR_INVALID_TOKEN, Boolean.TRUE);
            return null;
        }
        if (current == null) {
            // token 을 받은 뒤 지워진 사람, 또는 외부 발급자가 알려 준 사람이 QUVI 에 없다(등록된 사용자만 들어온다).
            request.setAttribute(ATTR_INVALID_TOKEN, Boolean.TRUE);
            request.setAttribute(ATTR_REFUSED_USER, userId);
            if (external) {
                log.warn("external issuer token rejected: {} (userId={}, surface={})",
                        refusedUserReason(userId), userId, surface);
            }
        } else {
            request.setAttribute(ATTR_TOKEN_IDENTITY, Boolean.TRUE);
        }
        return current;
    }

    // 비밀번호 문(web 로그인·MCP initialize)과 같은 기한을 잰다 — token 은 호출마다 사람을 세우므로 호출마다 잰다. quvi-data 자신이 낸
    // token 은 재지 않는다: 이미 web 로그인을 지난 사람의 chat 이 쓰는 것이라, 재면 그 로그인이 선 session 이 기한 다음 날 중간에 끊긴다.
    private boolean refusedBySystemExpiry(HttpServletRequest request, String userId, McpSurface surface) {
        try {
            systemExpiry.requireNotExpired();
            return false;
        } catch (BusinessException e) {
            log.warn("MCP access token 거절: {} (userId={}, surface={})", e.getMessage(), userId, surface);
            request.setAttribute(ATTR_INVALID_TOKEN, Boolean.TRUE);
            request.setAttribute(ATTR_REFUSED_USER, userId);
            return true;
        }
    }

    // "내 client 가 계속 401" 문의를 이 한 줄로 가르게 한다 — 없는 계정·지운 id·만료/회수된 계정.
    private String refusedUserReason(String userId) {
        return switch (userRoleService.actorFor(userId).kind()) {
            case DELETED_ID -> "user id deleted";
            case STOPPED -> "user expired or revoked";
            default -> "user not registered";
        };
    }

    private McpSession sessionOf(HttpServletRequest request) {
        // session 없는 revision 은 Mcp-Session-Id 를 무시한다 — 대조할 session 이 없다.
        return McpServer.declaresStatelessVersion(request) ? null
                : sessionStore.peek(request.getHeader(McpServer.SESSION_HEADER)).orElse(null);
    }

}
