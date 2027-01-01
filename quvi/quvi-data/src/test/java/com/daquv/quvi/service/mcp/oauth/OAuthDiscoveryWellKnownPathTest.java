package com.daquv.quvi.service.mcp.oauth;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — OAuth AS 발견은 partner 가 RFC 의 well-known 자리(URL 의 path 앞에 끼운 곳)에 낸 metadata 를
 * issuer·MCP 엔드포인트의 URL 모양과 상관없이 찾는다. 연결 여부는 partner 의 설정이 정하지 URL 에 path 가 있느냐가 정하지 않는다.
 *
 * Rule: MC-M1
 */
class OAuthDiscoveryWellKnownPathTest {

    private static final String AS_METADATA = "{\"authorization_endpoint\":\"https://as.example/realms/acme/authorize\","
            + "\"token_endpoint\":\"https://as.example/realms/acme/token\","
            + "\"code_challenge_methods_supported\":[\"S256\"]}";

    private final List<String> called = new ArrayList<>();

    @Test
    void issuerWithPath_onlyRfc8414MetadataPublished_isFoundAtThePathInsertedLocation() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(
                "https://as.example/.well-known/oauth-authorization-server/realms/acme", AS_METADATA));

        OAuthEndpoints ep = discovery.resolve(server("https://mcp.example/mcp", "https://as.example/realms/acme/"));

        assertThat(ep.tokenEndpoint()).isEqualTo("https://as.example/realms/acme/token");
        assertThat(called).first().isEqualTo("https://as.example/.well-known/oauth-authorization-server/realms/acme");
    }

    @Test
    void issuerWithPath_onlyOidcDocumentPublished_isStillFoundAtTheAppendedLocation() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(
                "https://as.example/realms/acme/.well-known/openid-configuration", AS_METADATA));

        OAuthEndpoints ep = discovery.resolve(server("https://mcp.example/mcp", "https://as.example/realms/acme"));

        assertThat(ep.authorizationEndpoint()).isEqualTo("https://as.example/realms/acme/authorize");
    }

    @Test
    void issuerWithPath_rfc8414AppendedLocationOnly_staysAsTheLastFallback() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(
                "https://as.example/realms/acme/.well-known/oauth-authorization-server", AS_METADATA));

        OAuthEndpoints ep = discovery.resolve(server("https://mcp.example/mcp", "https://as.example/realms/acme"));

        assertThat(ep.issuer()).isEqualTo("https://as.example/realms/acme");
    }

    @Test
    void issuerWithoutPath_triesRfc8414ThenOidc_atTheOriginOnly() {
        assertThat(OAuthDiscoveryService.asMetadataUrls("https://as.example")).containsExactly(
                "https://as.example/.well-known/oauth-authorization-server",
                "https://as.example/.well-known/openid-configuration");
    }

    @Test
    void mcpEndpointWithPath_prmOnlyAtThePathInsertedLocation_givesTheIssuerWithoutAnIssuerSetting() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(
                "https://mcp.example/.well-known/oauth-protected-resource/tenant/mcp",
                "{\"resource\":\"https://mcp.example/tenant/mcp\",\"authorization_servers\":[\"https://as.example/realms/acme\"]}",
                "https://as.example/.well-known/oauth-authorization-server/realms/acme", AS_METADATA));

        OAuthEndpoints ep = discovery.resolve(server("https://mcp.example/tenant/mcp", null));

        assertThat(ep.issuer()).isEqualTo("https://as.example/realms/acme");
    }

    @Test
    void mcpEndpointWithPath_prmOnlyAtTheOrigin_isStillFound() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(
                "https://mcp.example/.well-known/oauth-protected-resource",
                "{\"resource\":\"https://mcp.example/tenant/mcp\",\"authorization_servers\":[\"https://as.example/realms/acme\"]}",
                "https://as.example/.well-known/oauth-authorization-server/realms/acme", AS_METADATA));

        OAuthEndpoints ep = discovery.resolve(server("https://mcp.example/tenant/mcp", null));

        assertThat(ep.issuer()).isEqualTo("https://as.example/realms/acme");
        assertThat(called).startsWith(
                "https://mcp.example/.well-known/oauth-protected-resource/tenant/mcp",
                "https://mcp.example/.well-known/oauth-protected-resource");
    }

    private OAuthDiscoveryService discoveryServing(Map<String, String> published) {
        EgressHttpClient egress = mock(EgressHttpClient.class);
        try {
            when(egress.getJson(any(), anyString(), any(), anyLong())).thenAnswer(inv -> {
                String url = inv.getArgument(1);
                called.add(url);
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

    private static RemoteMcpServer server(String endpoint, String issuer) {
        return RemoteMcpServer.builder()
                .id(1L).alias("partner").transport(McpTransport.HTTP)
                .endpoint(endpoint).oauthIssuer(issuer).enabled(true).build();
    }
}
