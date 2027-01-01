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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 다른 instance 에서 운영자가 끝낸 구독의 스트림은 다음 heartbeat 에 Forbidden 으로, 지워진 구독의 스트림은
 * NotFound 로 {@code terminated} 를 받고 닫히며, 끝나지 않은 구독의 스트림은 열려 있다.
 *
 * Rule: MEV-I9
 */
class McpEventStreamsEndedSubscriptionTest {

    private static final long UNIVERSE = 7L;
    // scheduler 가 끼어들지 않게 길게 두고 heartbeat 는 시험이 직접 부른다.
    private static final long HEARTBEAT_MS = 60_000;
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final Map<String, List<JsonNode>> frames = new ConcurrentHashMap<>();
    private final Map<String, AtomicInteger> completed = new ConcurrentHashMap<>();
    private McpEventStreams streams;

    @AfterEach
    void tearDown() {
        streams.stop();
    }

    @Test
    void cutAndDeletedSubscriptionsAreTerminatedAtTheNextHeartbeat() throws Exception {
        McpEventSubscription cut = subscription("cut");
        cut.setCutAt(Instant.EPOCH);
        McpEventSubscription live = subscription("live");
        McpEventStore store = mock(McpEventStore.class);
        // "gone" 은 저장소에 없다 — 다른 instance 에서 지워졌다.
        when(store.subscriptions(eq(UNIVERSE), any())).thenReturn(Map.of("cut", cut, "live", live));

        streams = new McpEventStreams(store, 60_000, HEARTBEAT_MS) {
            @Override
            SseEmitter newEmitter() {
                return recordingEmitter();
            }
        };
        for (String id : List.of("cut", "gone", "live")) {
            streams.open(subscription(id), TextNode.valueOf(id), McpEventCursor.of(null, 0), false, List.of());
        }

        streams.beat();

        awaitTrue(() -> completed.get("cut").get() > 0 && completed.get("gone").get() > 0
                && last("live", "notifications/events/heartbeat") != null);
        assertThat(last("cut", "notifications/events/terminated").path("params").path("error").path("code").asInt())
                .isEqualTo(McpEventException.FORBIDDEN);
        assertThat(last("gone", "notifications/events/terminated").path("params").path("error").path("code").asInt())
                .isEqualTo(McpEventException.NOT_FOUND);
        assertThat(streams.hasOpenStream("cut")).isFalse();
        assertThat(streams.hasOpenStream("gone")).isFalse();
        assertThat(streams.hasOpenStream("live")).isTrue();
        assertThat(last("live", "notifications/events/terminated")).isNull();
        assertThat(completed.get("live").get()).isZero();
    }

    // 스트림마다 emitter 를 하나씩 만든다 — 어느 스트림의 것인지는 첫 프레임(active)의 subscriptionId 로 안다.
    private SseEmitter recordingEmitter() {
        List<JsonNode> mine = new CopyOnWriteArrayList<>();
        AtomicInteger done = new AtomicInteger();
        return new SseEmitter(60_000L) {
            @Override
            public void send(SseEventBuilder builder) {
                builder.build().forEach(d -> {
                    JsonNode frame = read(String.valueOf(d.getData()));
                    if (frame == null) return;
                    if (mine.isEmpty()) {
                        String id = frame.path("params").path("_meta").path(McpEventStreams.META_SUBSCRIPTION_ID).asText();
                        frames.put(id, mine);
                        completed.put(id, done);
                    }
                    mine.add(frame);
                });
            }

            @Override
            public synchronized void complete() {
                done.incrementAndGet();
            }
        };
    }

    private JsonNode last(String subscriptionId, String method) {
        JsonNode found = null;
        for (JsonNode frame : frames.getOrDefault(subscriptionId, List.of())) {
            if (frame.path("method").asText().equals(method)) found = frame;
        }
        return found;
    }

    private static JsonNode read(String data) {
        try {
            return MAPPER.readTree(data);
        } catch (Exception e) {
            return null;
        }
    }

    private static McpEventSubscription subscription(String id) {
        McpEventSubscription s = new McpEventSubscription();
        s.setId(id);
        s.setUniverseId(UNIVERSE);
        s.setEventName("evt");
        return s;
    }

    private static void awaitTrue(BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!condition.getAsBoolean()) {
            assertThat(System.nanoTime()).as("condition not met in time").isLessThan(deadline);
            Thread.sleep(10);
        }
    }
}
