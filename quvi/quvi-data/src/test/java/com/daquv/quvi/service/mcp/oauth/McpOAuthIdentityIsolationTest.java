package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpAuthState;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.entity.McpUserGrant;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-06-08 MCP OAuth grant 가 공용 'qv_dev' 키로 저장돼 cross-user GWS 유출
 *  (사용자 A 인증 → 사용자 B 질문이 A 토큰으로 실행 → B 에게 A 의 메일/캘린더/드라이브 노출).
 *  신원이 ticket→auth_state→grant→조회 키로 chat 사용자 그대로 관통하고, 빈/누락 신원은 공용/타인 grant
 *  로 절대 대체되지 않고 거부됨(fail-closed)을 잠근다.
 *
 * Rule: MC-C5, MC-C6
 */
@ExtendWith(MockitoExtension.class)
class McpOAuthIdentityIsolationTest {

    @Mock private RemoteMcpServerRepository serverRepository;
    @Mock private McpUserGrantRepository grantRepository;
    @Mock private McpAuthStateRepository authStateRepository;
    @Mock private OAuthDiscoveryService discoveryService;
    @Mock private OAuthTokenClient tokenClient;

    private SecretCipher cipher;
    private McpOAuthService service;

    private static final OAuthEndpoints ENDPOINTS = new OAuthEndpoints(
            "https://q-play.daquv.com", "https://q-play.daquv.com/oauth/authorize",
            "https://q-play.daquv.com/oauth/token", List.of("S256"));

    @BeforeEach
    void setUp() {
        cipher = new SecretCipher(Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)), false);
        service = new McpOAuthService(serverRepository, grantRepository, authStateRepository,
                discoveryService, tokenClient, cipher,
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null), new PublicBaseUrl("https://quvi.example/v3"),
                TransactionOperations.withoutTransaction(),
                new RefreshTurns(RefreshTurns.Lease.ALWAYS, 1_000));
    }

    private RemoteMcpServer qplayServer() {
        return RemoteMcpServer.builder()
                .id(1L).alias("qplay").endpoint("https://q-play.daquv.com/mcp")
                .authMode(McpAuthMode.OAUTH).oauthClientId("quvi-qplay")
                .oauthClientSecretEnc(cipher.encrypt("client-secret"))
                .oauthScopes("openid email").build();
    }

    @Test
    void startAuthorization_persists_chat_user_not_default() {
        // Given
        RemoteMcpServer server = qplayServer();
        when(serverRepository.findByAlias("qplay")).thenReturn(Optional.of(server));
        when(discoveryService.resolve(server)).thenReturn(ENDPOINTS);

        // When
        service.startAuthorization("qplay", "seoy0316@daquv.com");

        // Then — auth_state.user_id 는 chat 사용자(email), 공용 default 아님
        ArgumentCaptor<McpAuthState> captor = ArgumentCaptor.forClass(McpAuthState.class);
        verify(authStateRepository).save(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo("seoy0316@daquv.com");
    }

    @Test
    void completeCallback_grant_inherits_chat_user_from_auth_state() {
        // Given — auth_state 가 A 의 email 을 운반
        RemoteMcpServer server = qplayServer();
        McpAuthState authState = McpAuthState.builder()
                .state("state-xyz").userId("seoy0316@daquv.com").mcpServerId(1L)
                .codeVerifier("verifier").redirectUri("https://quvi.example/v3/mcp/oauth/callback")
                .expiresAt(LocalDateTime.now().plusMinutes(5)).build();
        when(authStateRepository.findById("state-xyz")).thenReturn(Optional.of(authState));
        when(authStateRepository.consumeState("state-xyz")).thenReturn(1);
        when(serverRepository.findById(1L)).thenReturn(Optional.of(server));
        when(discoveryService.resolve(server)).thenReturn(ENDPOINTS);
        when(tokenClient.exchangeCode(anyString(), anyString(), anyString(), anyString(),
                anyString(), anyString(), anyString()))
                .thenReturn(new OAuthTokenResponse("access-tok", "refresh-tok", 3600, "openid email"));
        when(grantRepository.findByUserIdAndMcpServerId("seoy0316@daquv.com", 1L))
                .thenReturn(Optional.empty());

        // When
        service.completeCallback("state-xyz", "auth-code",
                Map.of(McpOAuthService.BROWSER_COOKIE_PREFIX + 1L, service.browserBinding("state-xyz")));

        // Then — grant.user_id == auth_state 의 chat 사용자 (승계)
        ArgumentCaptor<McpUserGrant> captor = ArgumentCaptor.forClass(McpUserGrant.class);
        verify(grantRepository).save(captor.capture());
        assertThat(captor.getValue().getUserId()).isEqualTo("seoy0316@daquv.com");
    }

    @Test
    void userAccessToken_for_other_user_without_grant_returns_empty() {
        // Given — A 의 grant 만 있고 B 의 grant 는 없음
        RemoteMcpServer server = qplayServer();
        when(grantRepository.findByUserIdAndMcpServerId("bystander@daquv.com", 1L))
                .thenReturn(Optional.empty());

        // When / Then — B 는 자기 grant 없음 → empty(=ConsentRequired), A 의 grant 로 절대 대체 안 됨
        assertThat(service.userAccessToken(server, "bystander@daquv.com")).isEmpty();
    }

    @Test
    void blank_or_missing_actor_is_refused_and_never_persisted() {
        // Given
        RemoteMcpServer server = qplayServer();

        // When / Then — null/""/"  " 모두 거부, auth_state/grant/ticket 저장·발급 0회
        for (String bad : Arrays.asList(null, "", "   ")) {
            assertThatThrownBy(() -> service.mintConsentTicket(server, bad))
                    .isInstanceOf(McpToolClient.McpClientException.class);
            assertThatThrownBy(() -> service.startAuthorization("qplay", bad))
                    .isInstanceOf(McpToolClient.McpClientException.class);
            assertThatThrownBy(() -> service.userAccessToken(server, bad))
                    .isInstanceOf(McpToolClient.McpClientException.class);
        }
        verify(authStateRepository, never()).save(any());
        verify(grantRepository, never()).save(any());
        // 빈 신원에선 가드가 최선두라 서버 조회조차 도달하지 않는다.
        verify(serverRepository, never()).findByAlias(anyString());
    }
}
