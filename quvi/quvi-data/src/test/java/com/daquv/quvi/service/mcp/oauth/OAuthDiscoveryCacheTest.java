package com.daquv.quvi.service.mcp.oauth;

import java.io.IOException;
import java.net.ConnectException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.service.mcp.McpToolClient;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — issuer 를 PRM 으로 얻는 MCP Server 도 한 번 발견한 뒤에는 요청을 하나도 내지 않고 같은 AS 엔드포인트를
 * 돌려준다. 그래서 MCP 서버 호스트가 잠깐 죽어도 refresh·동의 시작이 실패하지 않는다. 캐시는 설정 변경(evict) 때 비고,
 * 나중에 client secret 이 생긴 서버를 PRM 이 고른 AS 로 보내지 않는다.
 */
class OAuthDiscoveryCacheTest {

    private static final String ENDPOINT = "https://mcp.example/tenant/mcp";
    private static final String PRM_AT_PATH = "https://mcp.example/.well-known/oauth-protected-resource/tenant/mcp";
    private static final String AS_METADATA_URL = "https://as.example/.well-known/oauth-authorization-server/realms/acme";
    private static final String AS_METADATA = "{\"authorization_endpoint\":\"https://as.example/realms/acme/authorize\","
            + "\"token_endpoint\":\"https://as.example/realms/acme/token\","
            + "\"code_challenge_methods_supported\":[\"S256\"]}";
    private static final String PRM = "{\"resource\":\"" + ENDPOINT + "\","
            + "\"authorization_servers\":[\"https://as.example/realms/acme\"]}";

    private final List<String> called = new ArrayList<>();
    private boolean down;

    @Test
    void afterFirstDiscovery_resolveSendsNoRequest_evenWhenEveryHostIsDown() {
        OAuthDiscoveryService discovery = discovery();
        OAuthEndpoints first = discovery.resolve(server(null));
        called.clear();
        down = true;

        OAuthEndpoints again = discovery.resolve(server(null));

        assertThat(again).isEqualTo(first);
        assertThat(called).isEmpty();
    }

    @Test
    void evict_readsThePrmAgain() {
        OAuthDiscoveryService discovery = discovery();
        discovery.resolve(server(null));
        called.clear();

        discovery.evict();
        discovery.resolve(server(null));

        assertThat(called).contains(PRM_AT_PATH, AS_METADATA_URL);
    }

    @Test
    void clientSecretAddedAfterDiscovery_isRefused_notSentToThePrmIssuer() {
        OAuthDiscoveryService discovery = discovery();
        discovery.resolve(server(null));

        assertThatThrownBy(() -> discovery.resolve(server("enc-secret")))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("issuer");
    }

    private OAuthDiscoveryService discovery() {
        Map<String, String> published = Map.of(PRM_AT_PATH, PRM, AS_METADATA_URL, AS_METADATA);
        EgressHttpClient egress = mock(EgressHttpClient.class);
        try {
            when(egress.getJson(any(), anyString(), any(), anyLong())).thenAnswer(inv -> {
                String url = inv.getArgument(1);
                called.add(url);
                if (down) {
                    throw new ConnectException("Connection refused");
                }
                String body = published.get(url);
                if (body == null) {
                    throw new EgressHttpException(404, "HTTP 404 from " + url, "");
                }
                return body;
            });
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        OAuthDiscoveryService discovery = new OAuthDiscoveryService(egress);
        ReflectionTestUtils.setField(discovery, "timeoutMs", 5000L);
        return discovery;
    }

    private static RemoteMcpServer server(String clientSecretEnc) {
        return RemoteMcpServer.builder()
                .id(1L).alias("partner").transport(McpTransport.HTTP)
                .endpoint(ENDPOINT).oauthClientSecretEnc(clientSecretEnc).enabled(true).build();
    }
}
