package com.daquv.quvi.service.mcp;

import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.service.mcp.oauth.McpConsentRequiredException;
import com.daquv.quvi.service.mcp.oauth.McpOAuthService;

import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import java.util.Optional;

/**
 * {@link McpCredentialProvider} — 2점 모델(무인증 | OAuth 2.1) 강제. shared-secret 중간 티어 없음.
 *
 * <ul>
 *   <li>NONE → 헤더 없음.</li>
 *   <li>OAUTH + userId → per-user grant 의 access token(`Bearer …`). grant 없으면 {@link McpConsentRequiredException}.</li>
 *   <li>OAUTH + userId=null(discovery) → 헤더 없음. quvi-data 는 비-사용자(서비스/client_credentials) 자격을
 *       보유하지 않는다 — 파트너 계약상 {@code initialize}/{@code tools/list} 는 per-user 인증 없이 제공된다
 *       </li>
 * </ul>
 */
@Component
@RequiredArgsConstructor
public class DefaultMcpCredentialProvider implements McpCredentialProvider {

    private final McpOAuthService oauthService;

    @Override
    public Optional<String> authorizationHeader(RemoteMcpServer server, String userId) {
        McpAuthMode mode = server.getAuthMode() == null ? McpAuthMode.NONE : server.getAuthMode();
        if (mode == McpAuthMode.NONE) {
            return Optional.empty();
        }
        // OAUTH
        if (userId == null) {
            // discovery/시스템 컨텍스트(listTools/initialize) — 비-사용자 자격을 만들지 않는다.
            // 파트너 계약상 list/initialize 는 무인증 제공이므로 Authorization 헤더를 붙이지 않는다.
            return Optional.empty();
        }
        if (userId.isBlank()) {
            // userId==null 만이 의도된 무신원(discovery)이다. blank 는 chat 행위자 신원을 구하려다 실패한 것 —
            // 공용/타인 grant 로 진행하지 않고 fail-closed 로 거부한다(cross-identity 차단).
            throw new McpToolClient.McpClientException("계정 연결 필요 — 사용자 식별 불가");
        }
        return oauthService.userAccessToken(server, userId)
                .map(token -> "Bearer " + token)
                .or(() -> {
                    throw new McpConsentRequiredException(server.getAlias(), oauthService.authorizeInitUrl(server, userId));
                });
    }
}
