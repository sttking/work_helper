package com.daquv.quvi.service.mcp;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpHeaders;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EndpointHealth;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.service.mcp.oauth.OAuthDiscoveryService;
import com.daquv.quvi.service.mcp.oauth.OAuthEndpoints;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.info.BuildProperties;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — MCP server 의 endpoint 칸에 서버를 여럿 적으면 닿는 첫 서버로 호출이 가고, 서버를 가리키는 식별자(resource)는 늘
 * 첫 후보다. 쉼표가 든 주소 하나는 서버 하나다.
 *
 * Rule: ET-I6, ET-I7
 */
class HttpMcpToolClientFailoverTest {

    private final RemoteMcpServer server = RemoteMcpServer.builder()
            .id(7L).alias("redundant").transport(McpTransport.HTTP)
            .endpoint("http://mcp-down.invalid/mcp, http://mcp-up.invalid/mcp").enabled(true).build();

    @Test
    void endpointCandidates_keepTheWrittenOrder_andTheResourceIsAlwaysTheFirst() {
        assertThat(server.endpointCandidates()).containsExactly("http://mcp-down.invalid/mcp", "http://mcp-up.invalid/mcp");
        assertThat(server.primaryEndpoint()).isEqualTo("http://mcp-down.invalid/mcp");
    }

    @Test
    void oneAddressWithACommaInItsQuery_isOneServer() {
        RemoteMcpServer one = oauthServer(" https://a.example/mcp?tools=x,y ");

        assertThat(one.endpointCandidates()).containsExactly("https://a.example/mcp?tools=x,y");
        assertThat(one.primaryEndpoint()).isEqualTo("https://a.example/mcp?tools=x,y");
    }

    @SuppressWarnings("unchecked")
    @Test
    void theFirstServerIsUnreachable_theCallGoesToTheNextOne() throws Exception {
        List<String> called = new ArrayList<>();
        EgressHttpClient egress = mock(EgressHttpClient.class);
        when(egress.postRawCapped(any(), anyString(), anyString(), any(), anyLong(), anyInt())).thenAnswer(inv -> {
            String url = inv.getArgument(1);
            called.add(url);
            if (url.contains("mcp-down")) {
                throw new IOException("refused", new ConnectException("refused"));
            }
            HttpResponse<String> r = mock(HttpResponse.class);
            when(r.statusCode()).thenReturn(200);
            when(r.body()).thenReturn("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{\"protocolVersion\":\"2025-03-26\","
                    + "\"capabilities\":{},\"serverInfo\":{\"name\":\"s\",\"version\":\"1\"}}}");
            when(r.headers()).thenReturn(HttpHeaders.of(Map.of("Mcp-Session-Id", List.of("sess-1")), (a, b) -> true));
            return r;
        });
        ObjectProvider<BuildProperties> bp = mock(ObjectProvider.class);
        when(bp.getIfAvailable()).thenReturn(null);
        HttpMcpToolClient client = new HttpMcpToolClient(egress, (s, userId) -> Optional.empty(), bp);
        ReflectionTestUtils.setField(client, "responseTimeoutMs", 5000L);

        try {
            client.listTools(server);
        } catch (RuntimeException ignored) {
            // 도구 목록 응답은 이 시험의 관심이 아니다 — 어느 서버로 갔는지만 본다.
        }

        assertThat(called).startsWith("http://mcp-down.invalid/mcp", "http://mcp-up.invalid/mcp");
        assertThat(EndpointHealth.shared().isUp("http://mcp-down.invalid/mcp")).isFalse();
    }

    @Test
    void oauthDiscovery_theFirstServerIsUnreachable_theNextOneNamingTheFirstIsBelieved() throws Exception {
        List<String> called = new ArrayList<>();
        OAuthDiscoveryService discovery = discoveryWithFirstDown("http://oauth-down.invalid/mcp", called);

        OAuthEndpoints endpoints = discovery.resolve(oauthServer("http://oauth-down.invalid/mcp, http://oauth-up.invalid/mcp"));

        assertThat(endpoints.issuer()).isEqualTo("https://as.invalid");
        assertThat(called).startsWith("http://oauth-down.invalid/.well-known/oauth-protected-resource/mcp",
                "http://oauth-up.invalid/.well-known/oauth-protected-resource/mcp");
    }

    @Test
    void oauthDiscovery_theNextServerNamingItself_isNotBelieved() throws Exception {
        List<String> called = new ArrayList<>();
        OAuthDiscoveryService discovery = discoveryWithFirstDown("http://oauth-self.invalid/mcp", called);

        assertThatThrownBy(() -> discovery.resolve(
                oauthServer("http://oauth-down-2.invalid/mcp, http://oauth-self.invalid/mcp")))
                .isInstanceOf(McpToolClient.McpClientException.class);
        assertThat(called).contains("http://oauth-self.invalid/.well-known/oauth-protected-resource/mcp")
                .noneMatch(url -> url.contains("as.invalid"));
    }

    private static OAuthDiscoveryService discoveryWithFirstDown(String resource, List<String> called) throws IOException {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        when(egress.getJson(any(), anyString(), any(), anyLong())).thenAnswer(inv -> {
            String url = inv.getArgument(1);
            called.add(url);
            if (url.contains("oauth-down")) {
                throw new IOException("refused", new ConnectException("refused"));
            }
            if (url.contains("/.well-known/oauth-protected-resource")) {
                return "{\"resource\":\"" + resource + "\",\"authorization_servers\":[\"https://as.invalid\"]}";
            }
            return "{\"authorization_endpoint\":\"https://as.invalid/authorize\","
                    + "\"token_endpoint\":\"https://as.invalid/token\","
                    + "\"code_challenge_methods_supported\":[\"S256\"]}";
        });
        OAuthDiscoveryService discovery = new OAuthDiscoveryService(egress);
        ReflectionTestUtils.setField(discovery, "timeoutMs", 5000L);
        return discovery;
    }

    private static RemoteMcpServer oauthServer(String endpoint) {
        return RemoteMcpServer.builder()
                .id(8L).alias("oauth-redundant").transport(McpTransport.HTTP)
                .endpoint(endpoint).enabled(true).build();
    }
}
