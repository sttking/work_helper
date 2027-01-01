package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpAuthState;
import com.daquv.quvi.entity.McpTransport;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.RemoteMcpServerService;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionOperations;

import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-11-09 (#3004) 버려지거나 AS 에서 거절된 consent 의 auth_state 행(PKCE verifier 포함)이
 * callback 에서만 지워져 영원히 남았다. 만료된 행은 다음 authorize 가, 지운 MCP Server 의 행은 그 삭제가 걷는다.
 */
class McpAuthStateSweepIntegrationTest extends BaseIntegrationTest {

    private static final OAuthEndpoints ENDPOINTS = new OAuthEndpoints(
            "https://as.example", "https://as.example/oauth/authorize",
            "https://as.example/oauth/token", List.of("S256"));

    @Autowired private McpAuthStateRepository authStateRepository;
    @Autowired private RemoteMcpServerRepository serverRepository;
    @Autowired private RemoteMcpServerService serverService;

    @Test
    void startAuthorization_removesExpiredStatesAndKeepsLiveOnes() {
        RemoteMcpServer server = oauthServer("auth-state-sweep-a");
        saveState("expired-state", server.getId(), LocalDateTime.now().minusMinutes(1));
        saveState("live-state", server.getId(), LocalDateTime.now().plusMinutes(5));

        OAuthDiscoveryService discovery = mock(OAuthDiscoveryService.class);
        when(discovery.resolve(any(RemoteMcpServer.class))).thenReturn(ENDPOINTS);
        McpOAuthService oauth = new McpOAuthService(serverRepository, mock(McpUserGrantRepository.class),
                authStateRepository, discovery, mock(OAuthTokenClient.class), mock(SecretCipher.class),
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
                new PublicBaseUrl("https://quvi.example/v3"),
                TransactionOperations.withoutTransaction(),
                new RefreshTurns(RefreshTurns.Lease.ALWAYS, 1_000));

        oauth.startAuthorization(server.getAlias(), "user1");

        List<String> left = authStateRepository.findAll().stream()
                .filter(s -> server.getId().equals(s.getMcpServerId()))
                .map(McpAuthState::getState).toList();
        assertThat(left).contains("live-state").doesNotContain("expired-state").hasSize(2);
    }

    @Test
    void deletingTheServer_removesItsPendingStates() {
        RemoteMcpServer server = oauthServer("auth-state-sweep-b");
        RemoteMcpServer other = oauthServer("auth-state-sweep-c");
        saveState("deleted-server-state", server.getId(), LocalDateTime.now().plusMinutes(5));
        saveState("other-server-state", other.getId(), LocalDateTime.now().plusMinutes(5));

        serverService.delete(server.getId());

        assertThat(authStateRepository.findAll()).extracting(McpAuthState::getState)
                .contains("other-server-state").doesNotContain("deleted-server-state");
    }

    private RemoteMcpServer oauthServer(String alias) {
        RemoteMcpServer server = serverService.createDisabled(new RemoteMcpServerService.Connection(
                alias, McpTransport.HTTP, "https://mcp.example/" + alias, null,
                McpAuthMode.OAUTH, "https://as.example", "client1", null));
        serverRepository.flush();
        return server;
    }

    private void saveState(String state, Long serverId, LocalDateTime expiresAt) {
        authStateRepository.saveAndFlush(McpAuthState.builder()
                .state(state).userId("user1").mcpServerId(serverId)
                .codeVerifier("verifier").redirectUri("https://quvi.example/v3/mcp/oauth/callback")
                .createdAt(LocalDateTime.now()).expiresAt(expiresAt)
                .build());
    }
}
