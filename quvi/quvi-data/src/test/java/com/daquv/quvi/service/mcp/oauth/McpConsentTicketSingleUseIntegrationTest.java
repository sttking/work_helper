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
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.RemoteMcpServerService;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionOperations;

import java.util.Base64;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 대화 기록에 남은 auth URL 의 ticket 은 발급된 MCP Server 에서 한 번만 행위자를 내준다.
 * 다시 열거나 다른 MCP Server 로 열면 거부해, 기록을 본 다른 사람이 자기 계정을 그 사용자의 grant 로 묶지 못한다.
 *
 * Rule: MC-C6
 */
class McpConsentTicketSingleUseIntegrationTest extends BaseIntegrationTest {

    @Autowired private McpAuthStateRepository authStateRepository;
    @Autowired private RemoteMcpServerRepository serverRepository;
    @Autowired private RemoteMcpServerService serverService;

    private McpOAuthService oauth;

    @BeforeEach
    void setUp() {
        oauth = new McpOAuthService(serverRepository, mock(McpUserGrantRepository.class),
                authStateRepository, mock(OAuthDiscoveryService.class), mock(OAuthTokenClient.class),
                mock(SecretCipher.class),
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
                new PublicBaseUrl("https://quvi.example/v3"),
                TransactionOperations.withoutTransaction(),
                new RefreshTurns(RefreshTurns.Lease.ALWAYS, 1_000));
    }

    @Test
    void ticket_yieldsTheActorOnce() {
        RemoteMcpServer server = oauthServer("consent-ticket-once");
        String ticket = oauth.mintConsentTicket(server, "user1");

        assertThat(oauth.resolveConsentTicket(ticket, server.getAlias())).isEqualTo("user1");
        assertThatThrownBy(() -> oauth.resolveConsentTicket(ticket, server.getAlias()))
                .isInstanceOf(McpToolClient.McpClientException.class);
    }

    @Test
    void ticket_isRefusedForAnotherServer_andStaysUsableForItsOwn() {
        RemoteMcpServer issued = oauthServer("consent-ticket-issued");
        RemoteMcpServer other = oauthServer("consent-ticket-other");
        String ticket = oauth.mintConsentTicket(issued, "user1");

        assertThatThrownBy(() -> oauth.resolveConsentTicket(ticket, other.getAlias()))
                .isInstanceOf(McpToolClient.McpClientException.class);
        assertThat(oauth.resolveConsentTicket(ticket, issued.getAlias())).isEqualTo("user1");
    }

    @Test
    void pendingTicketRow_isNotAcceptedAsCallbackState() {
        RemoteMcpServer server = oauthServer("consent-ticket-callback");
        oauth.mintConsentTicket(server, "user1");
        String handle = authStateRepository.findAll().stream()
                .filter(s -> server.getId().equals(s.getMcpServerId()))
                .map(McpAuthState::getState).findFirst().orElseThrow();

        assertThatThrownBy(() -> oauth.completeCallback(handle, "code", Map.of()))
                .isInstanceOf(McpToolClient.McpClientException.class);
        assertThat(authStateRepository.findById(handle)).isPresent();
    }

    private RemoteMcpServer oauthServer(String alias) {
        RemoteMcpServer server = serverService.createDisabled(new RemoteMcpServerService.Connection(
                alias, McpTransport.HTTP, "https://mcp.example/" + alias, null,
                McpAuthMode.OAUTH, "https://as.example", "client1", null));
        serverRepository.flush();
        return server;
    }
}
