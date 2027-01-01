package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.service.mcp.McpToolClient;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 원격 MCP Server 의 token 응답이 표준 error 코드를 주면, 사람의 grant 를 지우게 하는 것은 {@code invalid_grant}
 * 하나다. 설정 잘못({@code invalid_client} 등)·일시 장애(408·429·5xx)로 grant 를 지우면 그 사이 도구를 부른 모든 사람이 다시
 * 동의해야 했다.
 */
class OAuthTokenRejectionIsInvalidGrantOnlyTest {

    private static final String TOKEN = "https://as.example/token";

    @Test
    void invalidGrantDropsTheGrant() {
        assertThat(translate(400, "{\"error\":\"invalid_grant\"}")).isInstanceOf(OAuthGrantRejectedException.class);
    }

    @Test
    void aBodyWithoutAStandardErrorCodeStillDropsTheGrantOnA4xx() {
        // 표준 코드를 주지 않는 AS 는 죽은 refresh 에도 이렇게 온다 — 가를 근거가 없으니 지금처럼 거절로 둔다.
        assertThat(translate(400, "{\"detail\":\"refresh token expired\"}")).isInstanceOf(OAuthGrantRejectedException.class);
    }

    @Test
    void aConfigurationErrorOrATransientFailureKeepsTheGrant() {
        assertThat(translate(401, "{\"error\":\"invalid_client\"}")).isNotInstanceOf(OAuthGrantRejectedException.class);
        assertThat(translate(400, "{\"error\":\"unauthorized_client\"}")).isNotInstanceOf(OAuthGrantRejectedException.class);
        assertThat(translate(400, "{\"error\":\"invalid_scope\"}")).isNotInstanceOf(OAuthGrantRejectedException.class);
        assertThat(translate(408, "")).isNotInstanceOf(OAuthGrantRejectedException.class);
        assertThat(translate(429, "{\"error\":\"slow_down\"}")).isNotInstanceOf(OAuthGrantRejectedException.class);
        assertThat(translate(503, "{\"error\":\"invalid_grant\"}")).isNotInstanceOf(OAuthGrantRejectedException.class);
    }

    private static McpToolClient.McpClientException translate(int status, String body) {
        return OAuthTokenClient.translate(TOKEN, new EgressHttpException(status, "HTTP " + status, body));
    }
}
