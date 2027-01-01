package com.daquv.quvi.service.mcp.server;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 안 읽는 client 하나의 keepalive 쓰기가 반환하지 않아도 그 비용은 그 스트림 하나다.
 *
 * <p>잠그는 주장 셋: 다른 스트림의 keepalive 는 매 틱 계속 나가고, 쓰기가 한 keepalive 주기 넘게 안 끝난 스트림은
 * 회수되고, 회수된 스트림의 닫기는 막힌 쓰기를 잡은 그 스레드가 이어서 해 별도 스레드를 묶지 않는다. keepalive 순회 스레드에서 직접 쓰면 그 하나가 순회를 붙잡아 모든 스트림의 keepalive 와 유휴 회수가 멎는다.
 */
@Isolated
class McpServerStreamStalledClientTest {

    private static final long KEEPALIVE_MS = 100L;
    private static final long NO_IDLE_RECLAIM = 0L;

    private final CountDownLatch release = new CountDownLatch(1);
    private McpServerStreamStore streamStore;

    @AfterEach
    void tearDown() {
        release.countDown();
        if (streamStore != null) {
            streamStore.shutdown();
        }
    }

    @Test
    void stalledWriteCostsOnlyItsOwnStream() throws Exception {
        AtomicBoolean stalledOpened = new AtomicBoolean();
        AtomicInteger healthyFrames = new AtomicInteger();
        Queue<SseEmitter> emitters = new ConcurrentLinkedQueue<>();
        emitters.add(new SseEmitter(60_000L) {
            @Override
            public void send(SseEventBuilder builder) throws IOException {
                if (stalledOpened.compareAndSet(false, true)) {
                    return; // open 의 첫 프레임은 나가고, 그 뒤 client 가 읽기를 멈춘다
                }
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IOException("client gone");
            }
        });
        emitters.add(new SseEmitter(60_000L) {
            @Override
            public void send(SseEventBuilder builder) {
                healthyFrames.incrementAndGet();
            }
        });
        streamStore = new McpServerStreamStore(true, 60_000L, KEEPALIVE_MS, NO_IDLE_RECLAIM) {
            @Override
            SseEmitter newEmitter() {
                return emitters.remove();
            }
        };
        McpSession stalled = session("sid-stalled");
        McpSession healthy = session("sid-healthy");

        streamStore.open(stalled);
        streamStore.open(healthy);

        awaitTrue(() -> healthyFrames.get() >= 5); // open 1 + 틱 4 — 막힌 쓰기와 무관하게 계속 나간다
        awaitTrue(() -> !streamStore.isOpen(stalled.getSessionId()));
        assertThat(streamStore.isOpen(healthy.getSessionId())).isTrue();
    }

    @Test
    void reclaimedStalledStreamHoldsOneWriterThreadAndClosesAfterTheWrite() throws Exception {
        AtomicBoolean opened = new AtomicBoolean();
        AtomicInteger completes = new AtomicInteger();
        SseEmitter emitter = new SseEmitter(60_000L) {
            @Override
            public void send(SseEventBuilder builder) throws IOException {
                if (opened.compareAndSet(false, true)) {
                    return;
                }
                try {
                    release.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                throw new IOException("client gone");
            }

            @Override
            public synchronized void complete() {
                completes.incrementAndGet();
            }
        };
        streamStore = new McpServerStreamStore(true, 60_000L, KEEPALIVE_MS, NO_IDLE_RECLAIM) {
            @Override
            SseEmitter newEmitter() {
                return emitter;
            }
        };
        McpSession stalled = session("sid-stalled");
        // 다른 테스트의 store 가 쓰고 난 writer 는 풀에 60초 남는다 — 이 store 의 것만 센다.
        Set<Thread> others = writerThreads();

        streamStore.open(stalled);

        awaitTrue(() -> !streamStore.isOpen(stalled.getSessionId()));
        Thread.sleep(3 * KEEPALIVE_MS);
        Set<Thread> own = writerThreads();
        own.removeAll(others);
        assertThat(own).as("회수 뒤에도 막힌 쓰기 하나만 writer 를 잡는다").hasSize(1);
        assertThat(completes.get()).as("쓰기가 끝나기 전에는 닫지 않는다").isZero();

        release.countDown();
        awaitTrue(() -> completes.get() == 1);
    }

    private static Set<Thread> writerThreads() {
        return Thread.getAllStackTraces().keySet().stream()
                .filter(t -> "mcp-forward-stream-writer".equals(t.getName()) && t.isAlive())
                .collect(Collectors.toSet());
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
}
