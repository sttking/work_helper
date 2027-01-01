package com.daquv.quviagent.mcpregistry;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import com.daquv.quviagent.mcp.oauth.OAuthTokenClient;
import com.daquv.quviagent.mcp.oauth.OAuthTokenResponse;

/**
 * {@code SERVICE_TOKEN} 모드 MCP Server 의 무인 OAuth 2.0 {@code client_credentials} 토큰 캐시.
 * 만료 60초 전까지 재사용하고, 서버 등록이 변경·삭제되면 캐시를 비운다.
 */
final class ServiceTokenCache {

    private static final long RENEW_BEFORE_SECONDS = 60L;

    private record Cached(String accessToken, Instant expiresAt) {
        boolean fresh(Instant now) {
            return expiresAt != null && expiresAt.isAfter(now.plusSeconds(RENEW_BEFORE_SECONDS));
        }
    }

    private final OAuthTokenClient tokenClient;
    private final Clock clock;
    private final Map<String, Cached> cache = new ConcurrentHashMap<>();

    ServiceTokenCache(OAuthTokenClient tokenClient, Clock clock) {
        this.tokenClient = tokenClient;
        this.clock = clock;
    }

    String token(String serverName, String tokenUrl, String clientId, String clientSecret, String scope, String resource) {
        Instant now = clock.instant();
        Cached existing = cache.get(serverName);
        if (existing != null && existing.fresh(now)) {
            return existing.accessToken();
        }
        if (tokenUrl == null || tokenUrl.isBlank() || clientId == null || clientId.isBlank()) {
            throw new IllegalStateException("SERVICE_TOKEN 서버(" + serverName + ")에 token_url 또는 client_id 가 없습니다");
        }
        OAuthTokenResponse resp = tokenClient.clientCredentials(tokenUrl, clientId, clientSecret, scope, resource);
        long ttl = Math.max(resp.expiresIn(), 0L);
        Cached fresh = new Cached(resp.accessToken(), now.plusSeconds(ttl));
        cache.put(serverName, fresh);
        return fresh.accessToken();
    }

    void evict(String serverName) {
        if (serverName != null) {
            cache.remove(serverName);
        }
    }
}
