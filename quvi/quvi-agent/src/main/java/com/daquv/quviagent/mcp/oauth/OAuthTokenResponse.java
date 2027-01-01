package com.daquv.quviagent.mcp.oauth;

/**
 * token 엔드포인트의 답.
 *
 * @param refreshToken null 이면 서버가 refresh 를 돌리지 않았다 — 쥔 것을 그대로 쓴다
 * @param expiresIn    access token 의 수명(초)
 */
public record OAuthTokenResponse(String accessToken, String refreshToken, long expiresIn, String scope) {

    @Override
    public String toString() {
        return "OAuthTokenResponse[hidden]";
    }
}
