package com.daquv.quvi.service.mcp.oauth;

import java.io.IOException;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.service.mcp.McpToolClient;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — grant 를 지우지 않는 token 실패(설정 잘못·일시 장애·연결 실패)의 메시지는 tool-result 로 모델에 가서 답에
 * 옮겨질 수 있으므로, 인증 서버의 token endpoint 와 응답 body 를 싣지 않는다.
 */
class OAuthTokenFailureMessageOmitsEndpointTest {

    private static final String TOKEN = "https://as.internal.example/realms/x/token";
    private static final String DIAGNOSTIC = "db-node-7 stacktrace";

    @Test
    void aConfigurationErrorSaysOnlyThatTheServerRefused() {
        McpToolClient.McpClientException e = translate(401,
                "{\"error\":\"invalid_client\",\"error_description\":\"" + DIAGNOSTIC + "\"}");

        assertThat(e).isNotInstanceOf(OAuthGrantRejectedException.class);
        assertThat(e.getMessage()).doesNotContain("as.internal.example", DIAGNOSTIC).contains("401");
    }

    @Test
    void aTransientFailureSaysOnlyItsStatus() {
        McpToolClient.McpClientException e = translate(503, "<html>" + DIAGNOSTIC + "</html>");

        assertThat(e.getMessage()).doesNotContain("as.internal.example", DIAGNOSTIC).contains("503");
    }

    @Test
    void aConnectionFailureNamesNoEndpoint() throws IOException {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        when(egress.postForm(any(), anyString(), anyMap(), any(), anyLong()))
                .thenThrow(new IOException("Connection refused: " + TOKEN));
        OAuthTokenClient client = new OAuthTokenClient(egress);

        McpToolClient.McpClientException e = catchThrowableOfType(
                () -> client.refresh(TOKEN, "client", null, "rt", null), McpToolClient.McpClientException.class);

        assertThat(e.getMessage()).doesNotContain("as.internal.example");
    }

    // EgressHttpClient 가 만드는 것과 같은 꼴로 — 메시지에 URI 와 body 앞부분이 들어 있다.
    private static McpToolClient.McpClientException translate(int status, String body) {
        return OAuthTokenClient.translate(TOKEN,
                new EgressHttpException(status, "HTTP " + status + " from " + TOKEN + ": " + body, body));
    }
}
