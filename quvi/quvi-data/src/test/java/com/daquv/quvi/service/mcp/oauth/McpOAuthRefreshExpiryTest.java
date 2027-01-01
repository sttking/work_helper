package com.daquv.quvi.service.mcp.oauth;

import com.daquv.quvi.client.egress.EgressHttpClient;
import com.daquv.quvi.client.egress.EgressHttpException;
import com.daquv.quvi.config.PublicBaseUrl;
import com.daquv.quvi.entity.McpAuthMode;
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
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 2026-08-10 q-play grant 의 refresh_token 이 만료되자 MCP 도구가 전부 실패했고,
 *  재인증 경로가 열리지 않았다. {@code userAccessToken} 이 refresh 실패를 예외로 그대로 흘려보내
 *  {@code Optional.empty()} 에 도달하지 못했고 → ConsentRequired 가 발화하지 않았다. 죽은 grant 가 남아
 *  도구 호출마다 AS 를 두드려 400 이 연속 수백 줄 찍혔다.
 *
 *  <p>잠그는 것: (1) AS 가 4xx 로 거절하면 grant 는 죽은 것이므로 폐기하고 empty 를 반환해 호출자가
 *  재인증을 안내할 수 있게 한다. (2) 일시 장애(5xx·429·타임아웃)는 grant 를 건드리지 않는다.
 *  (3) 거절 판정은 HTTP status 로만 한다 — 표준 OAuth error body 를 주지 않는 AS 가 실재한다.
 *
 * Rule: MC-C5
 */
@ExtendWith(MockitoExtension.class)
class McpOAuthRefreshExpiryTest {

    @Mock private RemoteMcpServerRepository serverRepository;
    @Mock private McpUserGrantRepository grantRepository;
    @Mock private McpAuthStateRepository authStateRepository;
    @Mock private OAuthDiscoveryService discoveryService;
    @Mock private OAuthTokenClient tokenClient;
    @Mock private EgressHttpClient egress;

    private SecretCipher cipher;
    private McpOAuthService service;

    private static final String USER = "seoy0316@daquv.com";
    private static final String TOKEN_ENDPOINT = "https://q-play.daquv.com/oauth/token";
    private static final OAuthEndpoints ENDPOINTS = new OAuthEndpoints(
            "https://q-play.daquv.com", "https://q-play.daquv.com/oauth/authorize",
            TOKEN_ENDPOINT, List.of("S256"));

    /** 사고 당시 q-play 가 실제로 돌려준 body — 표준 {@code error=invalid_grant} 가 아니다. */
    private static final String QPLAY_400_BODY =
            "{\"detail\":\"invalid refresh_token: Signature has expired\"}";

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

    /** access 는 만료됐고 refresh 만 남은 grant — refresh 경로로 들어간다. */
    private McpUserGrant expiredAccessGrant() {
        return McpUserGrant.builder()
                .userId(USER).mcpServerId(1L)
                .accessTokenEnc("stale-access")
                .accessExpiresAt(LocalDateTime.now().minusMinutes(1))
                .refreshTokenEnc(cipher.encrypt("dead-refresh"))
                .createdAt(LocalDateTime.now().minusDays(31))
                .build();
    }

    private void givenRefreshThrows(RuntimeException failure) {
        McpUserGrant grant = expiredAccessGrant();
        when(grantRepository.findByUserIdAndMcpServerId(USER, 1L)).thenReturn(Optional.of(grant));
        when(discoveryService.resolve(any())).thenReturn(ENDPOINTS);
        when(tokenClient.refresh(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(failure);
    }

    @Test
    void rejected_refresh_discards_grant_and_yields_empty_so_consent_can_fire() {
        // Given — AS 가 refresh 를 거절(만료된 refresh_token)
        givenRefreshThrows(new OAuthGrantRejectedException("OAuth token 요청 거절", 400, "invalid_grant", null));

        // When
        Optional<String> token = service.userAccessToken(qplayServer(), USER);

        // Then — empty 여야 호출자(credential provider)가 ConsentRequired 로 재인증 링크를 낸다
        assertThat(token).isEmpty();
        // 죽은 grant 를 남기면 도구 호출마다 AS 를 다시 두드린다
        verify(grantRepository).delete(any(McpUserGrant.class));
        verify(grantRepository, never()).save(any());
    }

    @Test
    void transient_refresh_failure_keeps_grant() {
        // Given — AS 일시 장애 (5xx·타임아웃). grant 는 여전히 유효할 수 있다.
        givenRefreshThrows(new McpToolClient.McpClientException("OAuth token 엔드포인트 호출 실패"));

        // When / Then — 실패는 전파하되 grant 는 보존. 여기서 지우면 AS 가 한 번 흔들릴 때
        // 전 사용자가 재인증을 하게 된다.
        assertThatThrownBy(() -> service.userAccessToken(qplayServer(), USER))
                .isInstanceOf(McpToolClient.McpClientException.class);
        verify(grantRepository, never()).delete(any(McpUserGrant.class));
    }

    // ── 거절 판정은 status 로만 (OAuthTokenClient) ──────────────────────────────

    private OAuthTokenClient tokenClientOverEgress() {
        OAuthTokenClient client = new OAuthTokenClient(egress);
        ReflectionTestUtils.setField(client, "timeoutMs", 30_000L);
        return client;
    }

    private void givenTokenEndpointReturns(int status, String body) throws Exception {
        when(egress.postForm(any(), anyString(), anyMap(), any(), anyLong()))
                .thenThrow(new EgressHttpException(status, "HTTP " + status + " from " + TOKEN_ENDPOINT + ": " + body));
    }

    @Test
    void nonstandard_400_body_is_still_a_rejection() throws Exception {
        // Given — q-play 는 {"detail": …} 를 준다. body 의 error 코드로 판정했다면 놓쳤을 응답이다.
        givenTokenEndpointReturns(400, QPLAY_400_BODY);

        // When / Then
        assertThatThrownBy(() -> tokenClientOverEgress()
                .refresh(TOKEN_ENDPOINT, "quvi-qplay", "secret", "dead-refresh", "https://q-play.daquv.com/mcp"))
                .isInstanceOf(OAuthGrantRejectedException.class);
    }

    @Test
    void server_error_and_throttling_are_not_rejections() throws Exception {
        // Given / When / Then — 503 은 일시 장애
        givenTokenEndpointReturns(503, "upstream down");
        assertThatThrownBy(() -> tokenClientOverEgress()
                .refresh(TOKEN_ENDPOINT, "quvi-qplay", "secret", "live-refresh", "https://q-play.daquv.com/mcp"))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .isNotInstanceOf(OAuthGrantRejectedException.class);
    }

    @Test
    void rate_limit_is_not_a_rejection() throws Exception {
        // Given — 429 는 4xx 지만 throttling 이다. 거절로 보면 부하 스파이크가 전원 재인증이 된다.
        givenTokenEndpointReturns(429, "slow down");

        // When / Then
        assertThatThrownBy(() -> tokenClientOverEgress()
                .refresh(TOKEN_ENDPOINT, "quvi-qplay", "secret", "live-refresh", "https://q-play.daquv.com/mcp"))
                .isInstanceOf(McpToolClient.McpClientException.class)
                .isNotInstanceOf(OAuthGrantRejectedException.class);
    }

    @Test
    void rotated_refresh_token_replaces_the_stored_one() {
        // Given — AS 가 회전된 refresh 를 함께 준다(활성 사용자가 30일 벽에 안 부딪히는 조건)
        McpUserGrant grant = expiredAccessGrant();
        when(grantRepository.findByUserIdAndMcpServerId(USER, 1L)).thenReturn(Optional.of(grant));
        when(discoveryService.resolve(any())).thenReturn(ENDPOINTS);
        when(tokenClient.refresh(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(new OAuthTokenResponse("fresh-access", "rotated-refresh", 3600, "openid email"));

        // When
        Optional<String> token = service.userAccessToken(qplayServer(), USER);

        // Then
        assertThat(token).contains("fresh-access");
        assertThat(cipher.decrypt(grant.getRefreshTokenEnc())).isEqualTo("rotated-refresh");
    }

    @Test
    void refresh_without_rotation_preserves_the_stored_one() {
        // Given — 회전을 안 주는 AS. 기존 refresh 를 지우면 다음 갱신이 불가능해진다.
        McpUserGrant grant = expiredAccessGrant();
        when(grantRepository.findByUserIdAndMcpServerId(USER, 1L)).thenReturn(Optional.of(grant));
        when(discoveryService.resolve(any())).thenReturn(ENDPOINTS);
        when(tokenClient.refresh(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(new OAuthTokenResponse("fresh-access", null, 3600, "openid email"));

        // When
        service.userAccessToken(qplayServer(), USER);

        // Then
        assertThat(cipher.decrypt(grant.getRefreshTokenEnc())).isEqualTo("dead-refresh");
    }
}
