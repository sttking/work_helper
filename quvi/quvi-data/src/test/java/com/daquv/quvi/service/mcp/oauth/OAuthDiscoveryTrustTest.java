package com.daquv.quvi.service.mcp.oauth;

import java.io.IOException;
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
 * Purpose: boundary — MCP 서버가 PRM 으로 알려 준 AS 는 그 PRM 의 resource 가 이 MCP 엔드포인트이고 AS 와 그 엔드포인트가
 * https 일 때만 믿으며, client secret 이 있는 MCP Server 는 설정한 issuer 로만 간다. 뚫린 MCP 서버나 http 길의 중간자가
 * 고른 token 엔드포인트로 client secret·refresh token 이 가지 않게 하는 경계다.
 */
class OAuthDiscoveryTrustTest {

    private static final String ENDPOINT = "https://mcp.example/tenant/mcp";
    private static final String PRM_AT_PATH = "https://mcp.example/.well-known/oauth-protected-resource/tenant/mcp";
    private static final String PRM_AT_ROOT = "https://mcp.example/.well-known/oauth-protected-resource";
    private static final String AS_METADATA_URL = "https://as.example/.well-known/oauth-authorization-server/realms/acme";
    private static final String AS_METADATA = "{\"authorization_endpoint\":\"https://as.example/realms/acme/authorize\","
            + "\"token_endpoint\":\"https://as.example/realms/acme/token\","
            + "\"code_challenge_methods_supported\":[\"S256\"]}";

    private final List<String> called = new ArrayList<>();

    @Test
    void prmNamingAnotherResource_isNotTrusted_andItsAsIsNeverAsked() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(
                PRM_AT_PATH, prm("https://other.example/mcp", "https://evil.example"),
                "https://evil.example/.well-known/oauth-authorization-server", AS_METADATA));

        assertThatThrownBy(() -> discovery.resolve(server(ENDPOINT, null, null)))
                .isInstanceOf(McpToolClient.McpClientException.class);
        assertThat(called).noneMatch(url -> url.contains("evil.example"));
    }

    @Test
    void prmWithoutResource_isNotTrusted() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(
                PRM_AT_PATH, "{\"authorization_servers\":[\"https://as.example/realms/acme\"]}",
                AS_METADATA_URL, AS_METADATA));

        assertThatThrownBy(() -> discovery.resolve(server(ENDPOINT, null, null)))
                .isInstanceOf(McpToolClient.McpClientException.class);
        assertThat(called).noneMatch(url -> url.contains("as.example"));
    }

    @Test
    void prmAtTheOriginRoot_namingTheOrigin_isTrusted() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(
                PRM_AT_ROOT, prm("https://mcp.example/", "https://as.example/realms/acme"),
                AS_METADATA_URL, AS_METADATA));

        OAuthEndpoints ep = discovery.resolve(server(ENDPOINT, null, null));

        assertThat(ep.tokenEndpoint()).isEqualTo("https://as.example/realms/acme/token");
    }

    @Test
    void prmNamingAnHttpIssuer_isRefused_beforeAnyRequestToIt() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(
                PRM_AT_PATH, prm(ENDPOINT, "http://as.example/realms/acme")));

        assertThatThrownBy(() -> discovery.resolve(server(ENDPOINT, null, null)))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("https");
        assertThat(called).noneMatch(url -> url.contains("as.example"));
    }

    @Test
    void httpsIssuer_whoseMetadataGivesAnHttpTokenEndpoint_isRefused() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(
                AS_METADATA_URL, AS_METADATA.replace("https://as.example/realms/acme/token", "http://as.example/token")));

        assertThatThrownBy(() -> discovery.resolve(server(ENDPOINT, "https://as.example/realms/acme", null)))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("https");
    }

    @Test
    void clientSecretWithoutIssuer_isRefused_withoutReadingThePrm() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(
                PRM_AT_PATH, prm(ENDPOINT, "https://as.example/realms/acme"),
                AS_METADATA_URL, AS_METADATA));

        assertThatThrownBy(() -> discovery.resolve(server(ENDPOINT, null, "enc-secret")))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .hasMessageContaining("issuer");
        assertThat(called).isEmpty();
    }

    @Test
    void clientSecretWithIssuer_usesTheIssuerSetting() {
        OAuthDiscoveryService discovery = discoveryServing(Map.of(AS_METADATA_URL, AS_METADATA));

        OAuthEndpoints ep = discovery.resolve(server(ENDPOINT, "https://as.example/realms/acme", "enc-secret"));

        assertThat(ep.tokenEndpoint()).isEqualTo("https://as.example/realms/acme/token");
        assertThat(called).noneMatch(url -> url.contains("oauth-protected-resource"));
    }

    private static String prm(String resource, String issuer) {
        return "{\"resource\":\"" + resource + "\",\"authorization_servers\":[\"" + issuer + "\"]}";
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

    private static RemoteMcpServer server(String endpoint, String issuer, String clientSecretEnc) {
        return RemoteMcpServer.builder()
                .id(1L).alias("partner").transport(McpTransport.HTTP)
                .endpoint(endpoint).oauthIssuer(issuer).oauthClientSecretEnc(clientSecretEnc).enabled(true).build();
    }
}
