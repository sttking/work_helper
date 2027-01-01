package com.daquv.quvi.service.mcp.server.oauth;

import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.McpOAuthGrantRepository;
import com.daquv.quvi.repository.OAuthCodeUseRepository;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 다른 instance 에서 거둔 권한은 access token 검증에서 {@code CACHE_MS} 미만 동안만 더 살아 있고, 그
 * 창이 차면 더는 받아들여지지 않는다.
 *
 * Rule: MSF-IA6
 */
class McpOAuthGrantCacheWindowTest {

    private static final class MutableClock extends Clock {
        Instant now = Instant.parse("2026-11-19T00:00:00Z");

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }
    }

    private final Map<String, String> store = new HashMap<>();
    private final MutableClock clock = new MutableClock();
    private McpOAuthGrantStore verifying;
    private McpOAuthGrantStore revoking;

    @BeforeEach
    void setUp() {
        TextStoreService textStore = mock(TextStoreService.class);
        when(textStore.read(any(TextStoreEntityType.class), anyString(), anyString()))
                .thenAnswer(inv -> store.get(inv.getArgument(1) + "|" + inv.getArgument(2)));
        doAnswer(inv -> store.put(inv.getArgument(1) + "|" + inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
        doAnswer(inv -> store.keySet().removeIf(k -> k.startsWith(inv.getArgument(1) + "|")))
                .when(textStore).deleteByEntity(any(TextStoreEntityType.class), anyString());
        // 두 instance 가 같은 저장소를 본다 — 거두는 쪽의 cache 비우기는 검증하는 쪽에 닿지 않는다.
        McpOAuthGrantRepository rows = InMemoryGrantRows.create();
        verifying = new McpOAuthGrantStore(textStore, rows, mock(OAuthCodeUseRepository.class), clock);
        revoking = new McpOAuthGrantStore(textStore, rows, mock(OAuthCodeUseRepository.class), clock);
    }

    @Test
    void aGrantRevokedElsewhereIsServedFromCacheUntilTheWindowFills() {
        McpOAuthGrantStore.Grant grant = verifying.create("user1", "client-1", "Claude",
                "https://quvi.example/mcp", "{}", clock.millis());
        assertThat(verifying.findCached("user1", grant.grantId())).isPresent();

        revoking.revoke("user1", grant.grantId());

        clock.advance(Duration.ofMillis(McpOAuthGrantStore.CACHE_MS - 1));
        assertThat(verifying.findCached("user1", grant.grantId())).as("창 안에서는 앞서 읽은 권한을 쓴다").isPresent();

        clock.advance(Duration.ofMillis(1));
        assertThat(verifying.findCached("user1", grant.grantId())).as("창이 차면 다시 읽어 거둔 것을 본다").isEmpty();
    }
}
