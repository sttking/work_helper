package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.McpAuthMode;
import com.daquv.quvi.entity.McpUserGrant;
import com.daquv.quvi.entity.RemoteMcpServer;
import com.daquv.quvi.repository.McpAuthStateRepository;
import com.daquv.quvi.repository.McpUserGrantRepository;
import com.daquv.quvi.repository.RemoteMcpServerRepository;
import com.daquv.quvi.service.atrest.SecretCipher;
import com.daquv.quvi.service.mcp.server.oauth.McpOAuthSigningKey;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 사용자 grant 의 access token 은 refresh token 과 같은 at-rest 암호화 경로와 키 스위치를 탄다:
 * 키가 있으면 DB 에 marked value 로만 쓰이고, 키가 없으면 평문으로 쓰이며, 어느 쪽이든 호출자는 평문 token 을 받는다.
 *
 * Rule: SEC-I1, SEC-C2
 */
@ExtendWith(MockitoExtension.class)
class McpUserGrantAccessTokenAtRestTest {

    @Mock private RemoteMcpServerRepository serverRepository;
    @Mock private McpUserGrantRepository grantRepository;
    @Mock private McpAuthStateRepository authStateRepository;
    @Mock private OAuthDiscoveryService discoveryService;
    @Mock private OAuthTokenClient tokenClient;

    private static final String USER = "seoy0316@daquv.com";
    private static final OAuthEndpoints ENDPOINTS = new OAuthEndpoints(
            "https://q-play.daquv.com", "https://q-play.daquv.com/oauth/authorize",
            "https://q-play.daquv.com/oauth/token", List.of("S256"));

    @Test
    void refreshed_access_token_is_stored_encrypted_and_returned_as_plaintext() {
        // Given — 키가 주입된 배포, access 가 만료된 grant
        SecretCipher cipher = cipher(true);
        McpUserGrant grant = expiredGrant(cipher);
        givenRefreshReturns(grant, "fresh-access");

        // When
        Optional<String> token = service(cipher).userAccessToken(server(cipher), USER);

        // Then — DB 로 가는 값은 marked value 뿐이고, 호출자는 평문을 받는다
        assertThat(token).contains("fresh-access");
        assertThat(SecretCipher.isMarked(grant.getAccessTokenEnc())).isTrue();
        assertThat(grant.getAccessTokenEnc()).doesNotContain("fresh-access");
    }

    @Test
    void cached_access_token_is_decrypted_on_read() {
        // Given — 아직 살아 있는 암호화된 access token
        SecretCipher cipher = cipher(true);
        McpUserGrant grant = liveGrant(cipher.encrypt("cached-access"));
        when(grantRepository.findByUserIdAndMcpServerId(USER, 1L)).thenReturn(Optional.of(grant));

        // When / Then
        assertThat(service(cipher).userAccessToken(server(cipher), USER)).contains("cached-access");
    }

    @Test
    void access_token_cached_as_plaintext_before_encryption_is_still_usable() {
        // Given — 이 경로가 암호화되기 전에 평문으로 저장된, 아직 살아 있는 access token.
        // 읽지 못하면 배포 직후 모든 사용자가 만료 전까지 MCP 도구를 못 쓴다.
        SecretCipher cipher = cipher(true);
        McpUserGrant grant = liveGrant("legacy-plain-access");
        when(grantRepository.findByUserIdAndMcpServerId(USER, 1L)).thenReturn(Optional.of(grant));

        // When / Then
        assertThat(service(cipher).userAccessToken(server(cipher), USER)).contains("legacy-plain-access");
    }

    @Test
    void without_the_key_access_token_is_stored_plaintext() {
        // Given — 키가 없는 배포 (encryption off)
        SecretCipher cipher = cipher(false);
        McpUserGrant grant = expiredGrant(cipher);
        givenRefreshReturns(grant, "fresh-access");

        // When
        Optional<String> token = service(cipher).userAccessToken(server(cipher), USER);

        // Then
        assertThat(token).contains("fresh-access");
        assertThat(grant.getAccessTokenEnc()).isEqualTo("fresh-access");
    }

    private void givenRefreshReturns(McpUserGrant grant, String accessToken) {
        when(grantRepository.findByUserIdAndMcpServerId(USER, 1L)).thenReturn(Optional.of(grant));
        when(discoveryService.resolve(any())).thenReturn(ENDPOINTS);
        when(tokenClient.refresh(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(new OAuthTokenResponse(accessToken, null, 3600, "openid email"));
    }

    private McpOAuthService service(SecretCipher cipher) {
        McpOAuthService service = new McpOAuthService(serverRepository, grantRepository, authStateRepository,
                discoveryService, tokenClient, cipher,
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null), new PublicBaseUrl("https://quvi.example/v3"),
                TransactionOperations.withoutTransaction(),
                new RefreshTurns(RefreshTurns.Lease.ALWAYS, 1_000));
        return service;
    }

    private static SecretCipher cipher(boolean keyInjected) {
        return new SecretCipher(keyInjected
                ? Base64.getEncoder().encodeToString("0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8))
                : "", false);
    }

    private static RemoteMcpServer server(SecretCipher cipher) {
        return RemoteMcpServer.builder()
                .id(1L).alias("qplay").endpoint("https://q-play.daquv.com/mcp")
                .authMode(McpAuthMode.OAUTH).oauthClientId("quvi-qplay")
                .oauthClientSecretEnc(cipher.encrypt("client-secret"))
                .oauthScopes("openid email").build();
    }

    private static McpUserGrant expiredGrant(SecretCipher cipher) {
        return McpUserGrant.builder()
                .userId(USER).mcpServerId(1L)
                .accessTokenEnc(cipher.encrypt("stale-access"))
                .accessExpiresAt(LocalDateTime.now().minusMinutes(1))
                .refreshTokenEnc(cipher.encrypt("live-refresh"))
                .build();
    }

    private static McpUserGrant liveGrant(String storedAccessToken) {
        return McpUserGrant.builder()
                .userId(USER).mcpServerId(1L)
                .accessTokenEnc(storedAccessToken)
                .accessExpiresAt(LocalDateTime.now().plusHours(1))
                .build();
    }
}
