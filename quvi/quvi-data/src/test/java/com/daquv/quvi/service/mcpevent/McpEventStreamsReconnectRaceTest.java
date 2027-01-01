package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Purpose: invariant — 구독의 마지막 스트림이 쓰기 실패로 닫히는 바로 그때 같은 구독으로 새 스트림을 열어도, 새 스트림은 열린
 * 스트림으로 남아 알림과 heartbeat 를 받는다.
 *
 * Rule: MEV-I10
 */
class McpEventStreamsReconnectRaceTest {

    private static final int ROUNDS = 2_000;

    private McpEventStreams streams;
    // 다음에 만들 emitter 가 맞출 장벽 — null 이면 보통 emitter 다.
    private volatile CyclicBarrier nextGate;
    private volatile AtomicBoolean nextArmed;

    @AfterEach
    void tearDown() {
        streams.stop();
    }

    @Test
    void streamOpenedWhileTheLastOneIsRemovedStaysOpen() throws Exception {
        streams = new McpEventStreams(mock(McpEventStore.class), 60_000, 60_000) {
            @Override
            SseEmitter newEmitter() {
                CyclicBarrier gate = nextGate;
                AtomicBoolean armed = nextArmed;
                return new SseEmitter(60_000L) {
                    @Override
                    public void send(SseEventBuilder builder) throws IOException {
                        if (gate == null || !armed.get()) return;
                        try {
                            gate.await(5, TimeUnit.SECONDS);
                        } catch (Exception e) {
                            throw new IOException(e);
                        }
                        throw new IOException("client left");
                    }
                };
            }
        };

        for (int i = 0; i < ROUNDS; i++) {
            McpEventSubscription s = subscription("sub" + i);
            CyclicBarrier gate = new CyclicBarrier(2);
            AtomicBoolean armed = new AtomicBoolean();
            nextGate = gate;
            nextArmed = armed;
            streams.open(s, TextNode.valueOf("old"), McpEventCursor.of(null, 0), false, List.of());
            nextGate = null;
            armed.set(true);

            // 옛 스트림의 쓰기가 실패해 지워지는 것과 client 가 다시 여는 것을 겹친다.
            streams.publish(s, occurrence());
            gate.await(5, TimeUnit.SECONDS);
            streams.open(s, TextNode.valueOf("new"), McpEventCursor.of(null, 0), false, List.of());
        }

        awaitTrue(() -> IntStream.range(0, ROUNDS).allMatch(i -> streams.hasOpenStream("sub" + i)));
    }

    private static McpEventSubscription subscription(String id) {
        McpEventSubscription s = new McpEventSubscription();
        s.setId(id);
        s.setUniverseId(7L);
        s.setEventName("evt");
        return s;
    }

    private static McpEventSubscription.Occurrence occurrence() {
        McpEventSubscription.Occurrence o = new McpEventSubscription.Occurrence();
        o.setSeq(1);
        o.setEventId("e1");
        o.setTimestamp(Instant.EPOCH);
        o.setData(TextNode.valueOf("x"));
        return o;
    }

    private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("a reopened stream was left out of the open streams").isLessThan(deadline);
            Thread.sleep(10);
        }
    }
}
