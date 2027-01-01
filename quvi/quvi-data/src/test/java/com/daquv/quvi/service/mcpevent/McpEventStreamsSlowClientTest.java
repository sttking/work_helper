package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: incident — 안 읽는 client 하나의 스트림이 쓰기에서 막혀도 다른 스트림의 heartbeat 는 제때 나가고,
 * {@code publish} 를 부른 쪽(확인 tick)은 기다리지 않으며, 막힌 스트림은 버려진다.
 */
// 경과시간 상한을 단언한다 — 다른 테스트와 CPU 를 나눠 쓰면 상한이 부하 측정이 된다.
@Isolated
class McpEventStreamsSlowClientTest {

    private static final long UNIVERSE = 7L;
    private static final long HEARTBEAT_MS = 100;

    private final CountDownLatch release = new CountDownLatch(1);
    private McpEventStreams streams;

    @AfterEach
    void tearDown() {
        release.countDown();
        streams.stop();
    }

    @Test
    void blockedWriteDoesNotDelayOtherStreamsAndTheStreamIsDropped() throws Exception {
        McpEventStore store = mock(McpEventStore.class);
        McpEventSubscription slow = subscription("slow");
        McpEventSubscription fast = subscription("fast");
        when(store.subscriptions(eq(UNIVERSE), any())).thenReturn(Map.of("slow", slow, "fast", fast));

        List<String> fastFrames = new CopyOnWriteArrayList<>();
        AtomicBoolean block = new AtomicBoolean();
        Queue<SseEmitter> emitters = new ConcurrentLinkedQueue<>();
        emitters.add(new SseEmitter(60_000L) {
            @Override
            public void send(SseEventBuilder builder) throws IOException {
                if (!block.get()) return;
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
                builder.build().forEach(d -> fastFrames.add(String.valueOf(d.getData())));
            }
        });
        streams = new McpEventStreams(store, 60_000, HEARTBEAT_MS) {
            @Override
            SseEmitter newEmitter() {
                return emitters.remove();
            }
        };

        streams.open(slow, TextNode.valueOf("r1"), McpEventCursor.of(null, 0), false, List.of());
        streams.open(fast, TextNode.valueOf("r2"), McpEventCursor.of(null, 0), false, List.of());
        block.set(true);

        long start = System.nanoTime();
        streams.publish(slow, occurrence(1));
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)).isLessThan(1_000);

        awaitTrue(() -> fastFrames.stream().anyMatch(f -> f.contains("notifications/events/heartbeat")));
        awaitTrue(() -> !streams.hasOpenStream("slow"));
        assertThat(streams.hasOpenStream("fast")).isTrue();
    }

    private static McpEventSubscription subscription(String id) {
        McpEventSubscription s = new McpEventSubscription();
        s.setId(id);
        s.setUniverseId(UNIVERSE);
        s.setEventName("evt");
        return s;
    }

    private static McpEventSubscription.Occurrence occurrence(long seq) {
        return new McpEventSubscription.Occurrence(seq, "id-" + seq, Instant.EPOCH, TextNode.valueOf("x"));
    }

    private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition not met in time").isLessThan(deadline);
            Thread.sleep(10);
        }
    }
}
