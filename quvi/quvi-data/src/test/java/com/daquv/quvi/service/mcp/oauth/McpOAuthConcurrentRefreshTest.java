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
import org.springframework.transaction.support.TransactionOperations;

import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 만료를 함께 맞은 호출들이 같은 refresh token 을 동시에 보내, 재사용을 탈취로 보는 AS 가 grant 전체를 거두고
 *  사람이 약 한 시간마다 다시 연결해야 했다(2026-12-25, quring 에서 났고 같은 코드가 여기 있다). 한 프로세스 안에서든 여러
 *  프로세스에서든 refresh token 은 한 번만 나가고 모두가 그 새 access token 을 쓴다.
 *
 * Rule: MC-C5
 */
class McpOAuthConcurrentRefreshTest {

    private static final int CALLS = 3;
    private static final String USER = "user1";

    private final SecretCipher cipher = new SecretCipher(Base64.getEncoder().encodeToString(
            "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.UTF_8)), false);
    private final AtomicReference<McpUserGrant> row = new AtomicReference<>();
    private final AtomicInteger sent = new AtomicInteger();
    private final McpUserGrantRepository grants = mock(McpUserGrantRepository.class);
    private final OAuthDiscoveryService discovery = mock(OAuthDiscoveryService.class);
    private final OAuthTokenClient tokenClient = mock(OAuthTokenClient.class);

    @BeforeEach
    void expiredGrant() {
        row.set(McpUserGrant.builder().userId(USER).mcpServerId(1L).accessTokenEnc(cipher.encrypt("access-0"))
                .accessExpiresAt(LocalDateTime.now().minusMinutes(1)).refreshTokenEnc(cipher.encrypt("refresh-0"))
                .build());
        when(grants.findByUserIdAndMcpServerId(USER, 1L)).thenAnswer(i -> Optional.ofNullable(row.get()).map(this::copy));
        when(grants.save(any())).thenAnswer(i -> {
            row.set(copy(i.getArgument(0)));
            return i.getArgument(0);
        });
        doAnswer(i -> {
            row.set(null);
            return null;
        }).when(grants).delete(any());
        when(discovery.resolve(any())).thenReturn(new OAuthEndpoints("https://as.example", "https://as.example/authorize",
                "https://as.example/token", List.of("S256")));
        CountDownLatch overlap = new CountDownLatch(2);
        when(tokenClient.refresh(anyString(), anyString(), any(), anyString(), anyString())).thenAnswer(i -> {
            int turn = sent.incrementAndGet();
            overlap.countDown();
            // 겹치는 호출이 있으면 반드시 겹치게 — 둘째가 오거나 잠깐 지날 때까지 답을 붙든다.
            overlap.await(300, TimeUnit.MILLISECONDS);
            if (turn > 1) {
                throw new OAuthGrantRejectedException("OAuth token 요청 거절", 400, "invalid_grant", null);
            }
            return new OAuthTokenResponse("access-1", "refresh-1", 3600, "openid");
        });
    }

    @Test
    void callsInOneProcessShareOneRefresh() throws Exception {
        McpOAuthService service = instance(RefreshTurns.Lease.ALWAYS);

        assertThat(atOnce(List.of(service, service, service))).containsOnly(Optional.of("access-1"));
        assertThat(sent).hasValue(1);
        assertThat(row.get()).isNotNull();
    }

    @Test
    void callsInSeveralProcessesShareOneRefresh() throws Exception {
        Set<String> held = ConcurrentHashMap.newKeySet();
        RefreshTurns.Lease shared = new RefreshTurns.Lease() {
            @Override
            public boolean tryAcquire(String key, long seconds) {
                return held.add(key);
            }

            @Override
            public void release(String key) {
                held.remove(key);
            }
        };

        assertThat(atOnce(List.of(instance(shared), instance(shared), instance(shared))))
                .containsOnly(Optional.of("access-1"));
        assertThat(sent).hasValue(1);
        assertThat(held).isEmpty();
    }

    private McpOAuthService instance(RefreshTurns.Lease lease) {
        return new McpOAuthService(mock(RemoteMcpServerRepository.class), grants, mock(McpAuthStateRepository.class),
                discovery, tokenClient, cipher,
                new McpOAuthSigningKey(Base64.getEncoder().encodeToString(new byte[32]), null),
                new PublicBaseUrl("https://quvi.example"), TransactionOperations.withoutTransaction(),
                new RefreshTurns(lease, 5_000));
    }

    private List<Optional<String>> atOnce(List<McpOAuthService> services) throws Exception {
        RemoteMcpServer server = RemoteMcpServer.builder().id(1L).alias("acme").endpoint("https://as.example/mcp")
                .authMode(McpAuthMode.OAUTH).oauthClientId("quvi").oauthScopes("openid").build();
        ExecutorService pool = Executors.newFixedThreadPool(CALLS);
        try {
            CyclicBarrier start = new CyclicBarrier(CALLS);
            List<Future<Optional<String>>> running = new ArrayList<>();
            for (McpOAuthService service : services) {
                running.add(pool.submit(() -> {
                    start.await(10, TimeUnit.SECONDS);
                    return service.userAccessToken(server, USER);
                }));
            }
            List<Optional<String>> got = new ArrayList<>();
            for (Future<Optional<String>> one : running) {
                got.add(one.get(20, TimeUnit.SECONDS));
            }
            return got;
        } finally {
            pool.shutdownNow();
        }
    }

    private McpUserGrant copy(McpUserGrant g) {
        return McpUserGrant.builder().userId(g.getUserId()).mcpServerId(g.getMcpServerId())
                .accessTokenEnc(g.getAccessTokenEnc()).accessExpiresAt(g.getAccessExpiresAt())
                .refreshTokenEnc(g.getRefreshTokenEnc()).scopes(g.getScopes()).build();
    }
}
