package com.daquv.quvi.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.mcp.server.McpSurface;
import com.daquv.quvi.service.mcp.server.oauth.McpExternalIssuer;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthServer;

/**
 * Purpose: invariant — 신뢰하는 외부 발급자를 설정한 배포는 모든 표면의 protected resource metadata 가 그 발급자만 가리켜 client 가
 * 거기서 로그인하고, 그 발급자에게 요청할 scope(문 하나의 serverName)를 {@code scopes_supported} 로 안다 — 옛 별칭 {@code /mcp} 와
 * 배포 주소 자체의 문서도 같다.
 * 설정하지 않은 배포는 아무것도 달라지지 않는다.
 *
 * Rule: MSF-IA1
 */
class McpOAuthServerResourceMetadataTest {

    private static final String SELF = "https://quvi.example.com";
    private static final String EXTERNAL = "https://auth.example.com/realms/acme";

    private McpOAuthServer server;
    private McpExternalIssuer external;
    private McpOAuthServerController controller;

    @BeforeEach
    void setUp() {
        server = mock(McpOAuthServer.class);
        external = mock(McpExternalIssuer.class);
        when(server.protectedResourceMetadata(any(McpSurface.class))).thenAnswer(inv -> {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("resource", SELF + ((McpSurface) inv.getArgument(0)).getPath());
            json.put("authorization_servers", List.of(SELF));
            return json;
        });
        when(server.protectedResourceMetadata(isNull())).thenAnswer(inv -> {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("resource", SELF);
            json.put("authorization_servers", List.of(SELF));
            return json;
        });
        controller = new McpOAuthServerController(server, external);
    }

    @SuppressWarnings("unchecked")
    private List<String> authorizationServers(String surface) {
        return (List<String>) controller.protectedResource(surface).getBody().get("authorization_servers");
    }

    @Test
    void withATrustedIssuer_everySurfacePointsAtItAlone() {
        when(external.enabled()).thenReturn(true);
        when(external.issuer()).thenReturn(EXTERNAL);

        assertThat(authorizationServers("data")).containsExactly(EXTERNAL);
    }

    @Test
    void withATrustedIssuer_theDoorAdvertisesItsScope() {
        when(external.enabled()).thenReturn(true);
        when(external.issuer()).thenReturn(EXTERNAL);

        assertThat(controller.protectedResource("data").getBody().get("scopes_supported"))
                .isEqualTo(List.of(McpSurface.ONE.getServerName()));
    }

    /** The former operator surface's path has no document — it is not an address of the door. */
    @Test
    void theFormerOperatorPathHasNoDocument() {
        assertThat(controller.protectedResource("quvibot").getStatusCode().value()).isEqualTo(404);
    }

    /** 옛 별칭 /mcp 는 문 하나의 문서를 낸다 — 외부 발급자를 설정했는데 이 경로만 QUVI 자신을 가리키면 안 된다. */
    @Test
    void theLegacyAliasFollowsTheSameRule() {
        when(external.enabled()).thenReturn(true);
        when(external.issuer()).thenReturn(EXTERNAL);

        Map<String, Object> body = controller.protectedResourceLegacy().getBody();

        assertThat(body.get("authorization_servers")).isEqualTo(List.of(EXTERNAL));
        assertThat(body.get("scopes_supported")).isEqualTo(List.of(McpSurface.ONE.getServerName()));
    }

    /** 배포 주소 자체의 문서에서 발견한 client 도 외부 발급자로 가야 한다 — 이 문서는 표면 전부의 scope 를 낸다. */
    @Test
    void theRootDocumentFollowsTheSameRule() {
        when(external.enabled()).thenReturn(true);
        when(external.issuer()).thenReturn(EXTERNAL);

        Map<String, Object> body = controller.protectedResourceRoot().getBody();

        assertThat(body.get("authorization_servers")).isEqualTo(List.of(EXTERNAL));
        assertThat(body.get("scopes_supported")).isEqualTo(List.of(McpSurface.ONE.getServerName()));
    }

    @Test
    void withoutATrustedIssuer_nothingChanges() {
        when(external.enabled()).thenReturn(false);

        assertThat(authorizationServers("data")).containsExactly(SELF);
        assertThat(controller.protectedResource("data").getBody()).doesNotContainKey("scopes_supported");
        assertThat(controller.protectedResourceLegacy().getBody().get("authorization_servers"))
                .isEqualTo(List.of(SELF));
        assertThat(controller.protectedResourceRoot().getBody().get("authorization_servers"))
                .isEqualTo(List.of(SELF));
        assertThat(controller.protectedResourceRoot().getBody()).doesNotContainKey("scopes_supported");
    }
}
