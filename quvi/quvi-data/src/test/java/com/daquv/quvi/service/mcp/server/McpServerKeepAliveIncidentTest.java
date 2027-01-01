package com.daquv.quvi.service.mcp.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;

/**
 * Purpose: incident — 2026-08-24. MCP 정방향 스트림이 서버 전체 범위로 멎었다.
 *
 * <p>끊긴 client 의 emitter 에 keepalive 를 쓰다 실패해 정리하려고 {@code complete()} 를 불렀는데,
 * 그 {@code complete()} 가 {@code AsyncRequestNotUsableException} 을 던졌다. 그 호출이 catch 블록
 * <b>안</b>이라 예외가 밖으로 샜고, {@code scheduleAtFixedRate} 는 task 가 한 번 던지면 이후 실행을
 * <b>조용히 전부 취소</b>한다. SSE 는 첫 쓰기가 있어야 응답이 커밋되므로, 그 순간부터 <b>새로 여는
 * 스트림까지</b> 응답 헤더를 못 받아 프록시 경유 client 가 전부 무응답이 됐다.
 *
 * <p>잠그는 주장: <b>죽은 emitter 하나가 keepalive 순회도, session 개시도 깨뜨리지 못한다.</b>
 */
class McpServerKeepAliveIncidentTest {

    /** 스케줄러가 끼면 판정이 타이밍에 얽힌다 — keepAlive 는 테스트가 직접 부른다. */
    private static final long NO_SCHEDULED_KEEPALIVE = 3_600_000L;
    /** 이 테스트가 보는 회수 경로는 쓰기 실패 하나다 — 유휴 회수가 끼면 어느 쪽이 걷었는지 흐려진다. */
    private static final long NO_IDLE_RECLAIM = 0L;

    private McpServerStreamStore streamStore;

    @AfterEach
    void tearDown() {
        if (streamStore != null) {
            streamStore.shutdown();
        }
    }

    @Test
    void keepAliveSweepSurvivesAnEmitterThatThrowsOnBothSendAndComplete() throws Exception {
        streamStore = storeEmitting(DiesAfterOpenEmitter::new);
        streamStore.open(session("sid-a"));
        assertThat(streamStore.activeCount()).isEqualTo(1); // 개시 시점엔 살아 있었다

        assertThatCode(streamStore::keepAlive).doesNotThrowAnyException();

        awaitTrue(() -> streamStore.activeCount() == 0); // 죽은 스트림은 그 쓰기에서 걷힌다(writer 스레드)
    }

    @Test
    void openDoesNotFailWhenTheVeryFirstFrameCannotBeWritten() {
        // open 은 응답 커밋을 위해 첫 프레임을 즉시 흘린다. client 가 이미 사라진 뒤라도
        // session 개시 자체가 실패로 끝나면 안 된다 — 회수는 store 의 몫이다.
        streamStore = storeEmitting(DeadEmitter::new);

        assertThatCode(() -> streamStore.open(session("sid-b"))).doesNotThrowAnyException();

        assertThat(streamStore.activeCount()).isZero();
    }

    private McpServerStreamStore storeEmitting(Supplier<SseEmitter> factory) {
        return new McpServerStreamStore(true, 60_000L, NO_SCHEDULED_KEEPALIVE, NO_IDLE_RECLAIM) {
            @Override
            SseEmitter newEmitter() {
                return factory.get();
            }
        };
    }

    private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition not met in time").isLessThan(deadline);
            Thread.sleep(10);
        }
    }

    private static McpSession session(String sessionId) {
        return new McpSession(sessionId, McpSurface.BOT, "qv_op", 1L, System.currentTimeMillis());
    }

    private static AsyncRequestNotUsableException dead() {
        return new AsyncRequestNotUsableException("Response not usable after response errors.");
    }

    /** open 의 첫 프레임까지는 받고 그 뒤 죽는 응답 — keepalive 순회가 실패를 처음 만나는 형태. */
    private static class DiesAfterOpenEmitter extends SseEmitter {

        private boolean opened;

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            if (!opened) {
                opened = true;
                return;
            }
            throw dead();
        }

        @Override
        public void complete() {
            // 실물은 컨테이너가 unchecked 로 올려 보낸다 — complete() 가 IOException 을 선언하지 않으므로.
            throw new IllegalStateException(dead());
        }
    }

    /** 열 때부터 이미 끝나 있는 응답. */
    private static final class DeadEmitter extends DiesAfterOpenEmitter {

        @Override
        public void send(SseEventBuilder builder) throws IOException {
            throw dead();
        }
    }
}
