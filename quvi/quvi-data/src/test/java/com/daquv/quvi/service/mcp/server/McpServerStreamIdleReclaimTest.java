package com.daquv.quvi.service.mcp.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 버려진 수신 스트림의 회수는 <b>session 활동</b>이 판정한다.
 *
 * <p>quvi-data 가 죽은 스트림을 아는 수단이 keepalive 쓰기 실패뿐이면 좀비가 영영 안 걷힌다 — 12바이트
 * 주석을 web_quvi 프록시와 Cloud Run 너머로 쓰는 것은 상대가 사라져도 한참 성공하기 때문이다
 * (2026-09-16 측정 창 66초 전체에 "client 이탈" 회수 0건).
 *
 * <p>잠그는 주장 둘:
 * <ol>
 *   <li>session 이 유휴 상한을 넘게 조용하면 keepalive 순회가 그 스트림을 닫는다.</li>
 *   <li>session 이 조회된(= 요청이 온) 스트림은 같은 순회에서 살아남는다. 이 갈림이 없으면 회수가 아니라
 *       주기적 강제 끊기가 되어, 없애려던 재연결 루프가 이름만 바꿔 돌아온다.</li>
 * </ol>
 *
 * Rule: MSF-I11
 */
class McpServerStreamIdleReclaimTest {

    private static final long NO_KEEPALIVE = 3_600_000L;
    // 판정은 McpSession 에 넣은 시각으로 몬다 — sleep 으로 유휴를 만들면 병렬 빌드의 지연이 창을 넘어 갈림이 뒤집힌다.
    private static final long IDLE_MS = 60_000L;

    private McpServerStreamStore streamStore;

    @AfterEach
    void tearDown() {
        if (streamStore != null) {
            streamStore.shutdown();
        }
    }

    @Test
    void streamOfASilentSessionIsReclaimed() {
        streamStore = newStreamStore();
        McpSession quiet = silentSession();
        streamStore.open(quiet);

        streamStore.keepAlive();

        assertThat(streamStore.isOpen(quiet.getSessionId())).isFalse();
    }

    @Test
    void streamOfARecentlyTouchedSessionSurvives() {
        streamStore = newStreamStore();
        McpSession quiet = silentSession();
        McpSession busy = silentSession();
        streamStore.open(quiet);
        streamStore.open(busy);

        busy.touch(System.currentTimeMillis()); // ping·tools/call 이 session 시계를 돌린 것과 같다
        streamStore.keepAlive();

        assertThat(streamStore.isOpen(quiet.getSessionId())).isFalse();
        assertThat(streamStore.isOpen(busy.getSessionId())).isTrue();
    }

    @Test
    void idleOfZeroDisablesReclaim() {
        streamStore = new McpServerStreamStore(true, 60_000L, NO_KEEPALIVE, 0L);
        McpSession quiet = silentSession();
        streamStore.open(quiet);

        streamStore.keepAlive();

        assertThat(streamStore.isOpen(quiet.getSessionId())).isTrue();
    }

    private McpServerStreamStore newStreamStore() {
        // 스케줄러가 끼면 판정이 타이밍에 얽힌다 — keepAlive 는 테스트가 직접 부른다.
        return new McpServerStreamStore(true, 60_000L, NO_KEEPALIVE, IDLE_MS);
    }

    private McpSession silentSession() {
        return new McpSession("sid-" + System.nanoTime(), McpSurface.BOT, "qv_op", 1L,
                System.currentTimeMillis() - IDLE_MS * 3);
    }
}
