package com.daquv.quvi.service.mcp.oauth;

import java.util.List;

/**
 * AS metadata 에서 해석된 OAuth 엔드포인트 (RFC 8414 / OIDC discovery).
 *
 * @param authorizationEndpoint        authorize 엔드포인트 (브라우저 redirect 대상)
 * @param tokenEndpoint                token 엔드포인트 (code 교환·refresh·token exchange)
 * @param codeChallengeMethodsSupported PKCE 지원 메서드. S256 미포함이면 진행 거부(MCP 스펙 MUST).
 */
public record OAuthEndpoints(
        String issuer,
        String authorizationEndpoint,
        String tokenEndpoint,
        List<String> codeChallengeMethodsSupported
) {
    public boolean supportsS256() {
        return codeChallengeMethodsSupported != null
                && codeChallengeMethodsSupported.contains("S256");
    }
}
