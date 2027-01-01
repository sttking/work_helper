package com.daquv.quviagent.mcpregistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

import com.daquv.quviagent.mcp.McpAuthMode;
import com.daquv.quviagent.mcp.oauth.OAuthTokenClient;
import com.daquv.quviagent.mcp.oauth.OAuthTokenResponse;

class McpAuthModesTest {

    @Test
    void parseDefaultsToOAuthAndRejectsUnknown() {
        assertThat(McpAuthMode.parse(null)).isEqualTo(McpAuthMode.OAUTH);
        assertThat(McpAuthMode.parse("  ")).isEqualTo(McpAuthMode.OAUTH);
        assertThat(McpAuthMode.parse("shared_header")).isEqualTo(McpAuthMode.SHARED_HEADER);
        assertThat(McpAuthMode.parse("PERSONAL_KEY")).isEqualTo(McpAuthMode.PERSONAL_KEY);
        assertThat(McpAuthMode.parse("service_token")).isEqualTo(McpAuthMode.SERVICE_TOKEN);
        assertThat(McpAuthMode.parse("none")).isEqualTo(McpAuthMode.NONE);
        assertThatThrownBy(() -> McpAuthMode.parse("invalid_mode"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void serviceTokenCacheReusesFreshTokenAndRefreshesAfterEvict() {
        AtomicInteger calls = new AtomicInteger();
        OAuthTokenClient fakeClient = new OAuthTokenClient(null) {
            @Override
            public OAuthTokenResponse clientCredentials(String tokenEndpoint, String clientId, String clientSecret,
                                                        String scope, String resource) {
                int n = calls.incrementAndGet();
                return new OAuthTokenResponse("svc-token-" + n, null, 3600, scope);
            }
        };
        Clock fixed = Clock.fixed(Instant.parse("2026-12-20T00:00:00Z"), ZoneOffset.UTC);
        ServiceTokenCache cache = new ServiceTokenCache(fakeClient, fixed);

        String first = cache.token("billing", "https://auth.example.com/token", "cid", "csec", "read", "https://mcp.example.com");
        String second = cache.token("billing", "https://auth.example.com/token", "cid", "csec", "read", "https://mcp.example.com");
        assertThat(first).isEqualTo("svc-token-1");
        assertThat(second).isEqualTo("svc-token-1");
        assertThat(calls.get()).isEqualTo(1);

        cache.evict("billing");
        String third = cache.token("billing", "https://auth.example.com/token", "cid", "csec", "read", "https://mcp.example.com");
        assertThat(third).isEqualTo("svc-token-2");
        assertThat(calls.get()).isEqualTo(2);
    }
}
