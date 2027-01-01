package com.daquv.quvi.service.mcp.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — MCP 정방향 수신 스트림의 수량이 무엇으로 묶이는가.
 *
 * <p>잠그는 주장 둘:
 * <ol>
 *   <li>한 session 의 스트림은 하나다 — 재개시가 기존 것을 대체하므로 같은 client 가 다시 붙어도 수가
 *       늘지 않는다.</li>
 *   <li>session 이 만료되면 그 session 의 스트림도 함께 닫힌다 — 스트림이 session 보다 오래 살면 프록시 쪽
 *       커넥션이 emitter timeout(기본 30분)까지 묶인다. 다시 조회되지 않는 session 도 주기 순회가 걷으므로
 *       회수가 새 {@code initialize} 같은 트래픽에 기대지 않는다.</li>
 * </ol>
 *
 * <p>2026-08-24: 이 둘도 유휴 회수도 없어 활성 스트림이 20개까지 단조 증가했고, web_quvi 의 커넥션
 * 풀이 먼저 차서 채팅 질의가 502 로 떨어졌다. 사용자당 수량 상한은 그 대응으로 들어왔다가 걷혔다 —
 * 축출은 재연결 루프를, 거절은 정상 session 의 공존 실패를 낳았다. 지금 증식을 막는 것은 위 둘과 유휴
 * 회수({@code stream-idle-ms})이고, 하드 천장은 web_quvi 의 커넥션 풀이다.
 *
 * Rule: MSF-I11
 */
class McpServerStreamLifecycleTest {

    private static final long NO_KEEPALIVE = 3_600_000L;
    private static final long NO_IDLE_RECLAIM = 0L;
    private static final long TTL_SECONDS = 60L;

    private final MutableClock clock = new MutableClock(Instant.parse("2026-11-17T00:00:00Z"));
    private McpServerStreamStore streamStore;
    private McpSessionStore sessionStore;

    @AfterEach
    void tearDown() {
        if (streamStore != null) {
            streamStore.shutdown();
        }
    }

    @Test
    void reopeningTheSameSession_replacesItsStream() {
        streamStore = newStreamStore();
        McpSession session = session("qv_op", McpSurface.BOT);

        streamStore.open(session);
        streamStore.open(session);

        assertThat(streamStore.activeCount()).isEqualTo(1);
    }

    @Test
    void separateSessions_coexist() {
        streamStore = newStreamStore();

        streamStore.open(session("qv_op", McpSurface.BOT));
        streamStore.open(session("qv_op", McpSurface.BOT));
        streamStore.open(session("qv_op", McpSurface.BOT));

        assertThat(streamStore.activeCount()).isEqualTo(3);
    }

    @Test
    void expiredSession_closesItsStream() {
        streamStore = newStreamStore();
        sessionStore = new McpSessionStore(streamStore, TTL_SECONDS, clock);

        McpSession session = sessionStore.create(McpSurface.BOT, "qv_op", 1L);
        streamStore.open(session);
        assertThat(streamStore.isOpen(session.getSessionId())).isTrue();

        clock.advance(Duration.ofSeconds(TTL_SECONDS).plusMillis(1));
        assertThat(sessionStore.get(session.getSessionId())).isEmpty();
        assertThat(streamStore.isOpen(session.getSessionId())).isFalse();
    }

    @Test
    void sessionAtExactlyTheTtl_keepsItsStream() {
        streamStore = newStreamStore();
        sessionStore = new McpSessionStore(streamStore, TTL_SECONDS, clock);

        McpSession session = sessionStore.create(McpSurface.BOT, "qv_op", 1L);
        streamStore.open(session);

        clock.advance(Duration.ofSeconds(TTL_SECONDS));
        assertThat(sessionStore.get(session.getSessionId())).isPresent();
        assertThat(streamStore.isOpen(session.getSessionId())).isTrue();
    }

    @Test
    void periodicSweep_closesOnlyExpiredSessionsStreams_withoutAnyNewSession() {
        streamStore = newStreamStore();
        sessionStore = new McpSessionStore(streamStore, TTL_SECONDS, clock);

        McpSession stale = sessionStore.create(McpSurface.DATA, "user1", 1L);
        streamStore.open(stale);
        clock.advance(Duration.ofSeconds(TTL_SECONDS / 2));
        McpSession live = sessionStore.create(McpSurface.DATA, "user1", 1L);
        streamStore.open(live);
        clock.advance(Duration.ofSeconds(TTL_SECONDS / 2).plusMillis(1));

        sessionStore.sweepExpired();

        // peek 은 evict 하지 않으므로, 여기서 없으면 주기 순회가 지운 것이다 — 회수가 다음 initialize 를 기다리지 않는다.
        assertThat(sessionStore.peek(stale.getSessionId())).isEmpty();
        assertThat(streamStore.isOpen(stale.getSessionId())).isFalse();
        assertThat(sessionStore.peek(live.getSessionId())).isPresent();
        assertThat(streamStore.isOpen(live.getSessionId())).isTrue();
    }

    private McpServerStreamStore newStreamStore() {
        // keepalive 는 이 테스트에서 돌 필요가 없다 — 스케줄러가 끼면 수 판정이 타이밍에 얽힌다.
        return new McpServerStreamStore(true, 60_000L, NO_KEEPALIVE, NO_IDLE_RECLAIM);
    }

    private McpSession session(String userId, McpSurface surface) {
        return new McpSession("sid-" + userId + "-" + surface + "-" + System.nanoTime(),
                surface, userId, 1L, System.currentTimeMillis());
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
