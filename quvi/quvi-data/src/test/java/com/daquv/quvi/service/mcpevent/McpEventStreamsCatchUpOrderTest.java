package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.TextNode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 다른 instance 가 쌓은 알림을 스트림이 아직 못 받은 사이에 이 instance 가 더 새 알림을 쌓아도, 스트림은
 * 알림을 하나도 빠뜨리지 않고 차례대로 한 번씩 받는다.
 *
 * Rule: MEV-I10
 */
class McpEventStreamsCatchUpOrderTest {

    private static final long UNIVERSE = 7L;
    // scheduler 가 끼어들지 않게 길게 두고 heartbeat 는 시험이 직접 부른다.
    private static final long HEARTBEAT_MS = 60_000;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private McpEventStreams streams;

    @AfterEach
    void tearDown() {
        streams.stop();
    }

    @Test
    void newerOccurrencePublishedLocallyDoesNotSkipOneAppendedElsewhere() throws Exception {
        McpEventSubscription stored = subscription();
        stored.setEvents(List.of(occurrence(1), occurrence(2)));
        stored.setLastSeq(2);
        // 첫 heartbeat 는 저장소를 못 읽는다 — 1번(다른 instance 가 쌓음)을 따라잡기 전에 2번이 이 instance 에서 바로 나간다.
        AtomicBoolean readable = new AtomicBoolean();
        McpEventStore store = mock(McpEventStore.class);
        when(store.subscriptions(eq(UNIVERSE), any())).thenAnswer(inv -> {
            if (!readable.get()) throw new IllegalStateException("store unavailable");
            return Map.of("sub", stored);
        });

        List<String> eventIds = new CopyOnWriteArrayList<>();
        AtomicInteger heartbeats = new AtomicInteger();
        streams = new McpEventStreams(store, 60_000, HEARTBEAT_MS) {
            @Override
            SseEmitter newEmitter() {
                return new SseEmitter(60_000L) {
                    @Override
                    public void send(SseEventBuilder builder) {
                        builder.build().forEach(d -> {
                            JsonNode frame = read(String.valueOf(d.getData()));
                            if (frame == null) return;
                            String method = frame.path("method").asText();
                            if (method.equals("notifications/events/event")) {
                                eventIds.add(frame.path("params").path("eventId").asText());
                            } else if (method.equals("notifications/events/heartbeat")) {
                                heartbeats.incrementAndGet();
                            }
                        });
                    }
                };
            }
        };

        streams.open(subscription(), TextNode.valueOf("r1"), McpEventCursor.of(null, 0), false, List.of());
        streams.publish(stored, occurrence(2));
        streams.beat();
        awaitTrue(() -> heartbeats.get() >= 1);
        readable.set(true);
        streams.beat();

        awaitTrue(() -> heartbeats.get() >= 2);
        assertThat(eventIds).containsExactly("id-1", "id-2");
    }

    private static JsonNode read(String data) {
        try {
            return MAPPER.readTree(data);
        } catch (Exception e) {
            return null;
        }
    }

    private static McpEventSubscription subscription() {
        McpEventSubscription s = new McpEventSubscription();
        s.setId("sub");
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
