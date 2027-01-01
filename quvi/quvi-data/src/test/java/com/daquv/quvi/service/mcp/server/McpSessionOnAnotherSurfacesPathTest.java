package com.daquv.quvi.service.mcp.server;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 다른 표면 경로로 온 session id 는 404 로 거절될 뿐 그 session 의 시계를 돌리지 않는다. 돌리면
 * session id 만 쥔 사람이 자격 없이도 다른 표면의 session 과 그 수신 스트림을 끝없이 살려 둔다. 제 표면 경로의 조회는
 * 여전히 시계를 돌린다.
 *
 * Rule: MSF-I10
 */
class McpSessionOnAnotherSurfacesPathTest {

    private static final long TTL_SECONDS = 60L;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-13T00:00:00Z"));
    private final McpSessionStore store = new McpSessionStore(mock(McpServerStreamStore.class), TTL_SECONDS, clock);

    @Test
    void aLookupOnAnotherSurfaceIsEmptyAndLeavesTheClockAlone() {
        McpSession data = store.create(McpSurface.DATA, "user1", 1L, true);
        McpSession bot = store.create(McpSurface.BOT, "operator", null);
        long dataBefore = data.getLastAccessMs();
        long botBefore = bot.getLastAccessMs();
        clock.advance(Duration.ofSeconds(30));

        assertThat(store.get(data.getSessionId(), McpSurface.BOT)).isEmpty();
        assertThat(store.get(bot.getSessionId(), McpSurface.DATA)).isEmpty();
        assertThat(data.getLastAccessMs()).isEqualTo(dataBefore);
        assertThat(bot.getLastAccessMs()).isEqualTo(botBefore);
    }

    @Test
    void wrongSurfaceLookupsDoNotKeepASessionPastItsTtl() {
        McpSession data = store.create(McpSurface.DATA, "user1", 1L, true);
        for (int i = 0; i < 3; i++) {
            clock.advance(Duration.ofSeconds(TTL_SECONDS - 10));
            store.get(data.getSessionId(), McpSurface.BOT);
        }

        assertThat(store.get(data.getSessionId(), McpSurface.DATA)).isEmpty();
    }

    @Test
    void aLookupOnItsOwnSurfaceStillAdvancesTheClock() {
        McpSession data = store.create(McpSurface.DATA, "user1", 1L, true);
        long before = data.getLastAccessMs();
        clock.advance(Duration.ofSeconds(30));

        assertThat(store.get(data.getSessionId(), McpSurface.DATA)).contains(data);
        assertThat(data.getLastAccessMs()).isGreaterThan(before);
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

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
    }
}
