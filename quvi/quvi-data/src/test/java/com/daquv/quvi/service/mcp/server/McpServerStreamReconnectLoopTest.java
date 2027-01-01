package com.daquv.quvi.service.mcp.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — 2026-09-16, PoC. MCP 정방향 수신 스트림이 초당 1회 재연결을 무한히 돌았다.
 *
 * <p>상한을 넘길 때 <b>가장 오래된 스트림을 닫는</b> 정리 정책이 원인이었다. 닫힌 client 는 다시 열고,
 * 그 재개시가 또 하나를 닫는다 — 이득이 정확히 1인 되먹임이라 감쇠가 없어, 동시 수요가 상한을 한 번
 * 넘으면 영영 빠져나오지 못한다. 요청 시간이 3.1초로 균일했던 것도 부하가 아니라 이 고정점의 산수였다
 * (상한 3 ÷ 개시율 0.95/s).
 *
 * <p>그 정리 정책은 걷혔고(사용자당 수량 상한 자체가 없다) 이 테스트는 그 자리를 지킨다.
 *
 * <p>잠그는 주장: <b>스트림 개시는 다른 스트림을 닫지 않는다.</b> 몇 개가 열려 있든 먼저 열린 것들은
 * 그대로 살아 있고, 따라서 개시가 재연결을 낳는 되먹임이 성립하지 않는다.
 *
 * Rule: MSF-I11
 */
class McpServerStreamReconnectLoopTest {

    private static final long NO_KEEPALIVE = 3_600_000L;
    private static final long NO_IDLE_RECLAIM = 0L;
    private static final int ALREADY_OPEN = 3;

    private McpServerStreamStore streamStore;

    @AfterEach
    void tearDown() {
        if (streamStore != null) {
            streamStore.shutdown();
        }
    }

    @Test
    void openingMoreStreamsNeverClosesAnAlreadyOpenStream() {
        streamStore = new McpServerStreamStore(true, 60_000L, NO_KEEPALIVE, NO_IDLE_RECLAIM);
        List<String> admitted = new ArrayList<>();
        for (int i = 0; i < ALREADY_OPEN; i++) {
            admitted.add(open());
        }

        // 사고 당시의 모양 — 같은 (userId, surface) 로 계속 새 session 이 들어온다.
        for (int i = 0; i < 50; i++) {
            streamStore.open(session());
        }

        assertThat(streamStore.activeCount()).isEqualTo(ALREADY_OPEN + 50);
        assertThat(admitted).allSatisfy(sessionId ->
                assertThat(streamStore.isOpen(sessionId)).isTrue());
    }

    private String open() {
        McpSession session = session();
        assertThat(streamStore.open(session)).isNotNull();
        return session.getSessionId();
    }

    private McpSession session() {
        return new McpSession("sid-" + System.nanoTime(), McpSurface.BOT, "user1", 1L,
                System.currentTimeMillis());
    }
}
