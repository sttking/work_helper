package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.client.egress.EgressHttpException;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — refresh 거절의 메시지는 log 에 찍히므로 AS 응답 body 를 싣지 않는다. 표준 error body 를 주지 않는
 * AS 는 보낸 refresh_token 을 {@code detail} 에 되풀어 적을 수 있어, body 앞부분만 실어도 credential 이 log 에 남는다.
 */
class OAuthGrantRejectionMessageOmitsBodyTest {

    private static final String TOKEN = "https://as.example/token";
    private static final String REFRESH = "rt-0123456789abcdef";

    @Test
    void aNonstandardBodyEchoingTheRefreshTokenStaysOutOfTheMessage() {
        String body = "{\"detail\":\"invalid refresh_token: " + REFRESH + "\"}";

        OAuthGrantRejectedException rejected = rejectionOf(400, body);

        assertThat(rejected.getMessage()).doesNotContain(REFRESH).contains("400");
        assertThat(rejected.statusCode()).isEqualTo(400);
        assertThat(rejected.error()).isNull();
    }

    @Test
    void aStandardBodyLeavesOnlyItsErrorCode() {
        String body = "{\"error\":\"invalid_grant\",\"error_description\":\"unknown token " + REFRESH + "\"}";

        OAuthGrantRejectedException rejected = rejectionOf(400, body);

        assertThat(rejected.getMessage()).doesNotContain(REFRESH).contains("invalid_grant");
        assertThat(rejected.error()).isEqualTo("invalid_grant");
    }

    // EgressHttpClient 가 만드는 것과 같은 꼴로 — 메시지에 body 앞부분이 들어 있다.
    private static OAuthGrantRejectedException rejectionOf(int status, String body) {
        EgressHttpException http = new EgressHttpException(status, "HTTP " + status + " from " + TOKEN + ": " + body, body);
        return (OAuthGrantRejectedException) OAuthTokenClient.translate(TOKEN, http);
    }
}
