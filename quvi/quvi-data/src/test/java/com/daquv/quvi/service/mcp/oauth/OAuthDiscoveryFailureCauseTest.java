package com.daquv.quvi.service.mcp.oauth;

import java.io.IOException;

import javax.net.ssl.SSLHandshakeException;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.service.mcp.McpToolClient;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: refactor-safety — OAuth 발견이 끝내 실패하면 던지는 예외가 egress 의 실패(PKIX 등)를 cause 로 싣는다.
 * 원인을 잃으면 운영자는 발견이 실패했다는 것만 알고 왜인지는 모른다.
 */
class OAuthDiscoveryFailureCauseTest {

    private static final SSLHandshakeException PKIX =
            new SSLHandshakeException("PKIX path building failed");

    @Test
    void asMetadata_everyCandidateFails_theEgressFailureIsTheCause() {
        OAuthDiscoveryService discovery = discoveryFailingWith(PKIX);

        assertThatThrownBy(() -> discovery.resolve(server("https://mcp.example/mcp", "https://as.example/realms/acme")))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("AS metadata")
                .hasCause(PKIX);
    }

    @Test
    void prm_getFails_theEgressFailureIsTheCause() {
        OAuthDiscoveryService discovery = discoveryFailingWith(PKIX);

        assertThatThrownBy(() -> discovery.resolve(server("https://mcp.example/mcp", null)))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("PRM")
                .hasCause(PKIX);
    }

    private static OAuthDiscoveryService discoveryFailingWith(IOException failure) {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        try {
            when(egress.getJson(any(), anyString(), any(), anyLong())).thenThrow(failure);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        OAuthDiscoveryService discovery = new OAuthDiscoveryService(egress);
        ReflectionTestUtils.setField(discovery, "timeoutMs", 5000L);
        return discovery;
    }

    private static RemoteMcpServer server(String endpoint, String issuer) {
        return RemoteMcpServer.builder()
                .id(1L).alias("partner").transport(McpTransport.HTTP)
                .endpoint(endpoint).oauthIssuer(issuer).enabled(true).build();
    }
}
