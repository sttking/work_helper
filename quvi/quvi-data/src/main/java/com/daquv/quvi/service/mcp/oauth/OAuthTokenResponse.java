package com.daquv.quvi.service.mcp.oauth;

/**
 * token 엔드포인트 응답(JSON)의 관심 필드.
 *
 * @param accessToken  audience-bound bearer (MCP Server 호출용)
 * @param refreshToken 갱신 토큰 (refresh 회전 시 새 값일 수 있음 — null 이면 기존 유지)
 * @param expiresIn    access token 수명(초)
 * @param scope        실제 부여된 scope (공백 구분)
 */
public record OAuthTokenResponse(
        String accessToken,
        String refreshToken,
        long expiresIn,
        String scope
) {}
