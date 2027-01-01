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

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Purpose: property — 만료된 access token 의 refresh 는 AS 왕복(discovery·token POST) 동안 DB 트랜잭션을 하나도
 *  쥐지 않는다. 쥐면 AS 가 느리거나 멈출 때 만료를 맞은 호출마다 connection 이 응답 타임아웃만큼 묶여 풀이 빈다.
 *  트랜잭션을 나눈 대가로 생기는 틈 — AS 를 기다리는 사이 grant 가 지워지거나 다른 호출이 refresh 를 회전시킨 경우 —
 *  에서 지워진 grant 를 되살리거나 살아 있는 grant 를 지우지 않는 것도 함께 잠근다.
 */
@ExtendWith(MockitoExtension.class)
class McpOAuthRefreshTransactionBoundaryTest {

    @Mock private RemoteMcpServerRepository serverRepository;
    @Mock private McpUserGrantRepository grantRepository;
    @Mock private McpAuthStateRepository authStateRepository;
    @Mock private OAuthDiscoveryService discoveryService;
    @Mock private OAuthTokenClient tokenClient;

    private static final String USER = "user1";
    private static final OAuthEndpoints ENDPOINTS = new OAuthEndpoints(
            "https://as.example", "https://as.example/authorize", "https://as.example/token", List.of("S256"));

    private final RecordingTransactions tx = new RecordingTransactions();
    private final List<String> events = new ArrayList<>();
    private SecretCipher cipher;
    private McpOAuthService service;

    @BeforeEach
    void setUp() {
        cipher = new SecretCipher(Base64.getEncoder().encodeToString(
                "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)), false);
        service = new McpOAuthService(serverRepository, grantRepository, authStateRepository,
                discoveryService, tokenClient, cipher,
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
                new PublicBaseUrl("https://quvi.example"), tx,
                new RefreshTurns(RefreshTurns.Lease.ALWAYS, 1_000));
    }

    private RemoteMcpServer server() {
        return RemoteMcpServer.builder()
                .id(1L).alias("acme").endpoint("https://as.example/mcp")
                .authMode(McpAuthMode.OAUTH).oauthClientId("quvi")
                .oauthClientSecretEnc(cipher.encrypt("client-secret"))
                .oauthScopes("openid").build();
    }

    private McpUserGrant expiredAccessGrant(String refresh) {
        return McpUserGrant.builder()
                .userId(USER).mcpServerId(1L)
                .accessTokenEnc("stale-access")
                .accessExpiresAt(LocalDateTime.now().minusMinutes(1))
                .refreshTokenEnc(cipher.encrypt(refresh))
                .createdAt(LocalDateTime.now().minusDays(1))
                .build();
    }

    @Test
    void as_round_trips_run_with_no_transaction_open() throws Exception {
        // Given — 메서드에 @Transactional 이 붙으면 아래 기록과 무관하게 전 구간이 한 트랜잭션이 된다
        assertThat(McpOAuthService.class.getMethod("userAccessToken", RemoteMcpServer.class, String.class)
                .isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(McpOAuthService.class.isAnnotationPresent(Transactional.class)).isFalse();

        McpUserGrant grant = expiredAccessGrant("live-refresh");
        when(grantRepository.findByUserIdAndMcpServerId(USER, 1L)).thenReturn(Optional.of(grant));
        when(discoveryService.resolve(any())).thenAnswer(inv -> {
            events.add("discovery inTx=" + tx.open);
            return ENDPOINTS;
        });
        when(tokenClient.refresh(anyString(), anyString(), anyString(), anyString(), anyString())).thenAnswer(inv -> {
            events.add("refresh inTx=" + tx.open);
            return new OAuthTokenResponse("fresh-access", null, 3600, "openid");
        });
        when(grantRepository.save(any())).thenAnswer(inv -> {
            events.add("save inTx=" + tx.open);
            return inv.getArgument(0);
        });

        // When
        Optional<String> token = service.userAccessToken(server(), USER);

        // Then
        assertThat(token).contains("fresh-access");
        assertThat(events).containsExactly("discovery inTx=false", "refresh inTx=false", "save inTx=true");
    }

    @Test
    void grant_removed_while_waiting_for_the_as_is_not_brought_back() {
        // Given — 차례 앞과 뒤의 읽기엔 있었는데 AS 를 기다리는 사이 연결 해제·사용자 삭제로 지워졌다
        McpUserGrant grant = expiredAccessGrant("live-refresh");
        when(grantRepository.findByUserIdAndMcpServerId(USER, 1L))
                .thenReturn(Optional.of(grant), Optional.of(grant))
                .thenReturn(Optional.empty());
        when(discoveryService.resolve(any())).thenReturn(ENDPOINTS);
        when(tokenClient.refresh(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenReturn(new OAuthTokenResponse("fresh-access", "rotated", 3600, "openid"));

        // When
        Optional<String> token = service.userAccessToken(server(), USER);

        // Then — 저장하면 지운 grant 가 되살아난다. empty 면 호출자가 재인증을 안내한다
        assertThat(token).isEmpty();
        verify(grantRepository, never()).save(any());
    }

    @Test
    void rejection_does_not_discard_a_grant_another_call_already_rotated() {
        // Given — 이 호출이 보낸 refresh 는 거절됐지만, 그사이 사람이 다시 동의해 grant 는 살아 있다
        McpUserGrant sent = expiredAccessGrant("old-refresh");
        McpUserGrant rotated = expiredAccessGrant("rotated-refresh");
        when(grantRepository.findByUserIdAndMcpServerId(USER, 1L))
                .thenReturn(Optional.of(sent), Optional.of(sent))
                .thenReturn(Optional.of(rotated));
        when(discoveryService.resolve(any())).thenReturn(ENDPOINTS);
        when(tokenClient.refresh(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new OAuthGrantRejectedException("OAuth token 요청 거절", 400, "invalid_grant", null));

        // When
        Optional<String> token = service.userAccessToken(server(), USER);

        // Then
        assertThat(token).isEmpty();
        verify(grantRepository, never()).delete(any());
    }

    @Test
    void rejection_after_another_call_rotated_returns_its_fresh_access_token() {
        // Given — AS 는 invalid_grant, 그사이 다시 동의한 grant 에는 새 access token 이 있다
        McpUserGrant sent = expiredAccessGrant("old-refresh");
        McpUserGrant rotated = expiredAccessGrant("rotated-refresh");
        rotated.setAccessTokenEnc(cipher.encrypt("winner-access"));
        rotated.setAccessExpiresAt(LocalDateTime.now().plusMinutes(30));
        when(grantRepository.findByUserIdAndMcpServerId(USER, 1L))
                .thenReturn(Optional.of(sent), Optional.of(sent))
                .thenReturn(Optional.of(rotated));
        when(discoveryService.resolve(any())).thenReturn(ENDPOINTS);
        when(tokenClient.refresh(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new OAuthGrantRejectedException("OAuth token 요청 거절", 400, "invalid_grant", null));

        // When
        Optional<String> token = service.userAccessToken(server(), USER);

        // Then — empty 면 호출자가 살아 있는 연결에 재인증을 안내한다
        assertThat(token).contains("winner-access");
        verify(grantRepository, never()).delete(any());
    }

    @Test
    void rejection_of_the_stored_refresh_discards_the_grant() {
        // Given — 보낸 refresh 가 저장된 그대로인데 거절됐다: grant 는 죽었다
        McpUserGrant sent = expiredAccessGrant("old-refresh");
        when(grantRepository.findByUserIdAndMcpServerId(USER, 1L)).thenReturn(Optional.of(sent));
        when(discoveryService.resolve(any())).thenReturn(ENDPOINTS);
        when(tokenClient.refresh(anyString(), anyString(), anyString(), anyString(), anyString()))
                .thenThrow(new OAuthGrantRejectedException("OAuth token 요청 거절", 400, "invalid_grant", null));

        // When
        Optional<String> token = service.userAccessToken(server(), USER);

        // Then
        assertThat(token).isEmpty();
        verify(grantRepository).delete(sent);
    }

    /** 트랜잭션 경계만 기록하는 {@link TransactionOperations} — callback 은 그 자리에서 돈다. */
    private static final class RecordingTransactions implements TransactionOperations {
        boolean open;

        @Override
        public <T> T execute(TransactionCallback<T> action) throws TransactionException {
            open = true;
            try {
                return action.doInTransaction(new SimpleTransactionStatus());
            } finally {
                open = false;
            }
        }
    }
}
