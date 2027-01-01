package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpAuthState;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.McpToolClient;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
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
 * Purpose: incident — 2026-11-23 (#7272) callback 의 state 삭제가 메서드 트랜잭션에 묶여, 만료·토큰 교환 실패 등
 *  이후 실패마다 함께 롤백돼 실패한 state 가 만료까지 재사용될 수 있었다. state 는 검증보다 먼저, 호출자의
 *  트랜잭션과 무관하게 소비되고 두 번째 callback 은 거절돼야 한다.
 */
@ExtendWith(MockitoExtension.class)
class McpOAuthCallbackStateConsumptionTest {

    @Mock private RemoteMcpServerRepository serverRepository;
    @Mock private McpUserGrantRepository grantRepository;
    @Mock private McpAuthStateRepository authStateRepository;
    @Mock private OAuthDiscoveryService discoveryService;
    @Mock private OAuthTokenClient tokenClient;

    private static final OAuthEndpoints ENDPOINTS = new OAuthEndpoints(
            "https://as.example", "https://as.example/authorize", "https://as.example/token", List.of("S256"));

    private McpOAuthService service;

    @BeforeEach
    void setUp() {
        SecretCipher cipher = new SecretCipher(Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)), false);
        service = new McpOAuthService(serverRepository, grantRepository, authStateRepository,
                discoveryService, tokenClient, cipher,
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
                new PublicBaseUrl("https://quvi.example"), TransactionOperations.withoutTransaction(),
                new RefreshTurns(RefreshTurns.Lease.ALWAYS, 1_000));
    }

    private McpAuthState state(LocalDateTime expiresAt) {
        return McpAuthState.builder()
                .state("s1").userId("user1").mcpServerId(1L)
                .codeVerifier("verifier").redirectUri("https://quvi.example/mcp/oauth/callback")
                .expiresAt(expiresAt).build();
    }

    @Test
    void completeCallback_hasNoMethodTransaction() throws Exception {
        // 메서드 트랜잭션이 있으면 consumeState 의 삭제가 이후 예외와 함께 롤백된다
        assertThat(McpOAuthService.class.getMethod("completeCallback", String.class, String.class, Map.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(McpOAuthService.class.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void failedTokenExchange_stillConsumesTheState() {
        when(authStateRepository.findById("s1")).thenReturn(Optional.of(state(LocalDateTime.now().plusMinutes(5))));
        when(authStateRepository.consumeState("s1")).thenReturn(1);
        RemoteMcpServer server = RemoteMcpServer.builder()
                .id(1L).alias("acme").endpoint("https://as.example/mcp")
                .authMode(McpAuthMode.OAUTH).oauthClientId("quvi").build();
        when(serverRepository.findById(1L)).thenReturn(Optional.of(server));
        when(discoveryService.resolve(server)).thenReturn(ENDPOINTS);
        when(tokenClient.exchangeCode(any(), any(), any(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new McpToolClient.McpClientException("교환 실패"));

        assertThatThrownBy(() -> service.completeCallback("s1", "code",
                Map.of(McpOAuthService.BROWSER_COOKIE_PREFIX + 1L, service.browserBinding("s1"))))
                .isInstanceOf(McpToolClient.McpClientException.class);

        verify(authStateRepository).consumeState("s1");
        verify(grantRepository, never()).save(any());
    }

    @Test
    void expiredState_isConsumedBeforeItIsRefused() {
        when(authStateRepository.findById("s1")).thenReturn(Optional.of(state(LocalDateTime.now().minusMinutes(1))));
        when(authStateRepository.consumeState("s1")).thenReturn(1);

        assertThatThrownBy(() -> service.completeCallback("s1", "code", Map.of()))
                .isInstanceOf(McpToolClient.McpClientException.class);

        verify(authStateRepository).consumeState("s1");
    }

    @Test
    void replayedState_isRefusedWhenAnotherCallConsumedItFirst() {
        when(authStateRepository.findById("s1")).thenReturn(Optional.of(state(LocalDateTime.now().plusMinutes(5))));
        when(authStateRepository.consumeState("s1")).thenReturn(0);

        assertThatThrownBy(() -> service.completeCallback("s1", "code", Map.of()))
                .isInstanceOf(McpToolClient.McpClientException.class);

        verify(tokenClient, never()).exchangeCode(any(), any(), any(), any(), any(), any(), any());
    }
}
