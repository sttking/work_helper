package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: property — 같은 구독으로 {@code events/stream} 을 거듭 열어도 열려 있는 스트림은 구독당 상한을 넘지 않고,
 * 넘치면 가장 오래된 것이 닫히며 새로 연 것은 열려 있다.
 */
class McpEventStreamsPerSubscriptionCapTest {

    private McpEventStreams streams;

    @AfterEach
    void tearDown() {
        streams.stop();
    }

    @Test
    void openingBeyondTheCapClosesTheOldestStreams() throws Exception {
        List<AtomicInteger> completed = new ArrayList<>();
        List<SseEmitter> emitters = new ArrayList<>();
        streams = new McpEventStreams(mock(McpEventStore.class), 60_000, 60_000) {
            @Override
            SseEmitter newEmitter() {
                AtomicInteger count = new AtomicInteger();
                completed.add(count);
                SseEmitter emitter = new SseEmitter(60_000L) {
                    @Override
                    public synchronized void complete() {
                        count.incrementAndGet();
                    }
                };
                emitters.add(emitter);
                return emitter;
            }
        };

        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub");
        s.setUniverseId(7L);
        s.setEventName("evt");
        int total = McpEventStreams.MAX_PER_SUBSCRIPTION + 3;
        for (int i = 0; i < total; i++) {
            streams.open(s, TextNode.valueOf("r" + i), McpEventCursor.of(null, 0), false, List.of());
        }

        awaitTrue(() -> completed.stream().filter(c -> c.get() > 0).count() == 3);
        for (int i = 0; i < total; i++) {
            assertThat(completed.get(i).get()).as("stream %d closed", i).isEqualTo(i < 3 ? 1 : 0);
        }
        assertThat(streams.hasOpenStream("sub")).isTrue();
    }

    private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition not met in time").isLessThan(deadline);
            Thread.sleep(10);
        }
    }
}
