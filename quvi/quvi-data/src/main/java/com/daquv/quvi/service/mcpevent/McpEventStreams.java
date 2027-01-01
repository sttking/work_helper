package com.daquv.quvi.service.mcpevent;

import com.daquv.quvi.dto.mcpevent.McpEventSubscription;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

/**
 * push 로 받는 구독의 열린 {@code events/stream} 들 — 이 JVM 에 열린 것만 안다. 알림은 구독 칸에 먼저 쌓인다. 쌓은 instance 에 열린
 * 스트림에는 바로 흘리고, 그 밖의 스트림은 heartbeat 마다 구독 칸을 다시 읽어 아직 안 보낸 것을 보낸다 — 그래서 확인 tick 이 어느
 * instance 에서 돌든 스트림은 늦어도 한 heartbeat 안에 받는다. 보낸 자리는 스트림마다 seq 로 들고 있어 두 길이 겹쳐도 한 번만 간다.
 *
 * <p>스트림마다 30초 안에 {@code notifications/events/heartbeat} 를 보낸다 — client 는 그 두 배 동안 아무것도 안 오면 끊긴
 * 것으로 본다. SSE 주석이 아니라 data 프레임이어야 한다.
 *
 * <p>열린 뒤 스트림의 쓰기는 스트림마다 하나씩 도는 큐에서만 나간다 — 안 읽는 client 하나가 쓰기에서 막혀도 그 스트림의 큐만 서고,
 * heartbeat 와 {@link #publish} 를 부른 쪽은 기다리지 않는다. 쓰기가 다음 heartbeat 까지 안 풀린 스트림은 버린다.
 */
@Slf4j
@Component
public class McpEventStreams {

    static final String META_SUBSCRIPTION_ID = "io.modelcontextprotocol/subscriptionId";
    /** 구독 하나에 열어 둘 수 있는 스트림 — 구독은 사람마다 상한이 있으니 이것이 사람 하나가 쥘 수 있는 스트림의 상한을 정한다. */
    static final int MAX_PER_SUBSCRIPTION = 5;

    private static final ObjectMapper MAPPER = JsonMappers.DATE_AS_STRING;

    private final Map<String, List<Stream>> bySubscription = new ConcurrentHashMap<>();
    // 따라잡기가 실패 중인 Universe — 실패가 이어지는 동안 heartbeat 마다 WARN 을 쌓지 않고, 바뀔 때만 한 줄 남긴다.
    private final Set<Long> catchUpFailing = ConcurrentHashMap.newKeySet();
    private final McpEventStore store;
    private final ScheduledExecutorService heartbeat;
    private final ExecutorService writers;
    private final long timeoutMs;
    private final long heartbeatMs;

    public McpEventStreams(McpEventStore store,
                           @Value("${quvi.mcp-event.stream-timeout-ms:1800000}") long timeoutMs,
                           @Value("${quvi.mcp-event.heartbeat-ms:25000}") long heartbeatMs) {
        this.store = store;
        this.timeoutMs = timeoutMs;
        this.heartbeatMs = heartbeatMs;
        this.writers = Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r, "mcp-event-stream-writer");
            t.setDaemon(true);
            return t;
        });
        this.heartbeat = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "mcp-event-heartbeat");
            t.setDaemon(true);
            return t;
        });
        heartbeat.scheduleAtFixedRate(this::beat, heartbeatMs, heartbeatMs, TimeUnit.MILLISECONDS);
    }

    @PreDestroy
    void stop() {
        heartbeat.shutdownNow();
        writers.shutdownNow();
    }

    /** 열린 스트림 하나 — {@code requestId} 는 그 {@code events/stream} 요청의 JSON-RPC id 이고, 모든 알림의 subscriptionId 다. */
    private static final class Stream {
        private final Long universeId;
        private final String subscriptionId;
        private final String eventName;
        private final Instant createdAt;
        private final JsonNode requestId;
        private final SseEmitter emitter;
        /** 이 스트림이 보낸 마지막 seq — 쓰기 큐에서만 읽고 쓴다. */
        private long sent;
        private final Queue<Runnable> queue = new ArrayDeque<>();
        private boolean draining;
        private final AtomicBoolean beatQueued = new AtomicBoolean();
        /** 지금 하는 쓰기를 시작한 시각(epoch ms), 쓰고 있지 않으면 0. */
        private volatile long writingSince;

        private Stream(McpEventSubscription s, JsonNode requestId, SseEmitter emitter, long sent) {
            this.universeId = s.getUniverseId();
            this.subscriptionId = s.getId();
            this.eventName = s.getEventName();
            this.createdAt = s.getCreatedAt();
            this.requestId = requestId;
            this.emitter = emitter;
            this.sent = sent;
        }
    }

    /**
     * 스트림을 연다 — {@code active} 를 보내고, cursor 뒤에 쌓인 알림을 차례로 보낸 뒤 새 알림을 기다린다.
     *
     * @param replay cursor 뒤에 쌓인 알림
     */
    public SseEmitter open(McpEventSubscription s, JsonNode requestId, String cursor, boolean truncated,
                           List<McpEventSubscription.Occurrence> replay) {
        SseEmitter emitter = newEmitter();
        Stream stream = new Stream(s, requestId, emitter, McpEventCursor.parse(cursor).seq());
        emitter.onCompletion(() -> {
            if (remove(stream)) {
                log.debug("[mcp-event] 스트림 닫힘 (subscription={}, 활성 {}개)", stream.subscriptionId, activeCount());
            }
        });
        emitter.onTimeout(() -> {
            if (remove(stream)) {
                log.debug("[mcp-event] 스트림 제한 시간 만료 (subscription={}, 활성 {}개)", stream.subscriptionId, activeCount());
            }
            completeQuietly(emitter);
        });
        emitter.onError(e -> {
            if (remove(stream)) {
                log.debug("[mcp-event] 스트림 오류로 닫힘 (subscription={}, 활성 {}개): {}",
                        stream.subscriptionId, activeCount(), e.toString());
            }
        });
        ObjectNode active = MAPPER.createObjectNode();
        active.put("cursor", cursor);
        active.put("truncated", truncated);
        send(stream, "notifications/events/active", active);
        for (McpEventSubscription.Occurrence o : replay) {
            publishTo(stream, o);
        }
        // 목록에 넣고 빼는 일은 구독 칸마다 compute 안에서만 한다 — 마지막 스트림이 닫히며 빈 목록을 map 에서 치우는 사이에 넣으면
        // map 에 없는 목록에 들어가 publish·heartbeat 를 못 받는다.
        List<Stream> evicted = new ArrayList<>();
        bySubscription.compute(s.getId(), (k, open) -> {
            List<Stream> list = open == null ? new CopyOnWriteArrayList<>() : open;
            list.add(stream);
            // 새로 연 것을 남기고 가장 오래된 것을 닫는다 — 끊긴 줄 모르고 남은 옛 연결 때문에 다시 연결하는 client 가 막히지 않는다.
            while (list.size() > MAX_PER_SUBSCRIPTION) {
                evicted.add(list.remove(0));
            }
            return list;
        });
        log.debug("[mcp-event] 스트림 열림 (subscription={}, 활성 {}개)", s.getId(), activeCount());
        for (Stream oldest : evicted) {
            log.info("[mcp-event] 스트림 회수 — 구독당 상한 {}개를 넘어 가장 오래된 것을 닫는다 (subscription={}, 활성 {}개)",
                    MAX_PER_SUBSCRIPTION, s.getId(), activeCount());
            enqueue(oldest, () -> completeQuietly(oldest.emitter));
        }
        return emitter;
    }

    // 시험이 막히는 emitter 를 끼우는 자리.
    SseEmitter newEmitter() {
        return new SseEmitter(timeoutMs);
    }

    public void publish(McpEventSubscription s, McpEventSubscription.Occurrence occurrence) {
        for (Stream stream : bySubscription.getOrDefault(s.getId(), List.of())) {
            enqueue(stream, () -> {
                // 바로 앞 것까지 보낸 스트림에만 흘린다 — 다른 instance 가 쌓은 것을 아직 못 받은 스트림에 이것을 먼저 보내면 보낸 자리가
                // 그 너머로 뛰어 heartbeat 따라잡기가 빠진 것을 건너뛴다. 빈 자리째 heartbeat 가 차례로 채운다.
                if (occurrence.getSeq() == stream.sent + 1) publishTo(stream, occurrence);
            });
        }
    }

    /** 이 구독의 스트림을 끝낸다 — {@code terminated} 를 보내고 닫는다. */
    public void terminate(String subscriptionId, int code, String message) {
        List<Stream> streams = bySubscription.remove(subscriptionId);
        if (streams == null) return;
        log.info("[mcp-event] 구독이 끝나 스트림 {}개를 닫는다 (subscription={}, code={}, 활성 {}개)",
                streams.size(), subscriptionId, code, activeCount());
        for (Stream stream : streams) {
            ObjectNode params = MAPPER.createObjectNode();
            ObjectNode error = params.putObject("error");
            error.put("code", code);
            error.put("message", message);
            enqueue(stream, () -> {
                send(stream, "notifications/events/terminated", params);
                completeQuietly(stream.emitter);
            });
        }
    }

    public boolean hasOpenStream(String subscriptionId) {
        List<Stream> streams = bySubscription.get(subscriptionId);
        return streams != null && !streams.isEmpty();
    }

    /** 이 JVM 에 열린 스트림 수 — 운영 관측과 시험용. */
    public int activeCount() {
        return bySubscription.values().stream().mapToInt(List::size).sum();
    }

    private void publishTo(Stream stream, McpEventSubscription.Occurrence o) {
        if (o.getSeq() <= stream.sent) return;
        ObjectNode params = MAPPER.createObjectNode();
        params.put("eventId", o.getEventId());
        params.put("name", stream.eventName);
        params.put("timestamp", o.getTimestamp().toString());
        params.set("data", o.getData());
        params.put("cursor", McpEventCursor.of(stream.createdAt, o.getSeq()));
        if (send(stream, "notifications/events/event", params)) {
            stream.sent = o.getSeq();
        }
    }

    // 다른 instance 가 쌓은 알림을 따라잡고, 끝난 구독의 스트림을 닫은 뒤 heartbeat 를 보낸다. 구독 문서는 Universe 마다 한 번에
    // 읽고, 쓰기는 스트림의 큐에 맡긴다 — 여기서는 막히지 않는다. 시험은 scheduler 를 기다리지 않고 직접 부른다.
    void beat() {
        try {
            Map<Long, List<Stream>> byUniverse = new HashMap<>();
            bySubscription.values().forEach(streams -> streams.forEach(
                    stream -> byUniverse.computeIfAbsent(stream.universeId, k -> new ArrayList<>()).add(stream)));
            byUniverse.forEach(this::beatUniverse);
        } catch (Exception e) {
            log.debug("[mcp-event] heartbeat 실패: {}", e.toString());
        }
    }

    private void beatUniverse(Long universeId, List<Stream> streams) {
        Map<String, McpEventSubscription> subscriptions = null;
        try {
            subscriptions = store.subscriptions(universeId,
                    streams.stream().map(stream -> stream.subscriptionId).collect(Collectors.toSet()));
            if (catchUpFailing.remove(universeId)) {
                log.info("[mcp-event] 스트림 따라잡기 회복 (universeId={})", universeId);
            }
        } catch (Exception e) {
            // 실패하는 동안 다른 instance 가 쌓은 알림이 이 JVM 의 스트림에 가지 않는다 — 기본 수준에서 보여야 한다.
            if (catchUpFailing.add(universeId)) {
                log.warn("[mcp-event] 스트림 따라잡기 실패 (universeId={}, 스트림 {}개): {}",
                        universeId, streams.size(), e.toString());
            } else {
                log.debug("[mcp-event] 스트림 따라잡기 실패 (universeId={}): {}", universeId, e.toString());
            }
        }
        long now = System.currentTimeMillis();
        for (Stream stream : streams) {
            long since = stream.writingSince;
            if (since != 0 && now - since >= heartbeatMs) {
                drop(stream);
                continue;
            }
            McpEventSubscription s = null;
            if (subscriptions != null) {
                s = subscriptions.get(stream.subscriptionId);
                if (s == null || s.getCutAt() != null) {
                    terminate(stream.subscriptionId, s == null ? McpEventException.NOT_FOUND : McpEventException.FORBIDDEN,
                            s == null ? "The subscription no longer exists" : "An operator ended this subscription");
                    continue;
                }
            }
            if (stream.beatQueued.getAndSet(true)) continue;
            List<McpEventSubscription.Occurrence> events = s == null ? List.of() : s.getEvents();
            enqueue(stream, () -> {
                stream.beatQueued.set(false);
                for (McpEventSubscription.Occurrence o : events) {
                    publishTo(stream, o);
                }
                ObjectNode params = MAPPER.createObjectNode();
                params.put("cursor", McpEventCursor.of(stream.createdAt, stream.sent));
                send(stream, "notifications/events/heartbeat", params);
            });
        }
    }

    // 막힌 쓰기는 끊을 수 없다 — 그 큐 뒤에 complete 를 걸어 두면 쓰기가 실패하는 때(컨테이너의 쓰기 제한 시간) 닫힌다.
    private void drop(Stream stream) {
        if (remove(stream)) {
            log.info("[mcp-event] 스트림 회수 — 쓰기가 heartbeat 한 번 넘게 막혔다 (subscription={}, 활성 {}개)",
                    stream.subscriptionId, activeCount());
        }
        enqueue(stream, () -> completeQuietly(stream.emitter));
    }

    private void enqueue(Stream stream, Runnable task) {
        synchronized (stream.queue) {
            stream.queue.add(task);
            if (stream.draining) return;
            stream.draining = true;
        }
        writers.execute(() -> drain(stream));
    }

    private void drain(Stream stream) {
        while (true) {
            Runnable task;
            synchronized (stream.queue) {
                task = stream.queue.poll();
                if (task == null) {
                    stream.draining = false;
                    return;
                }
            }
            try {
                task.run();
            } catch (Exception e) {
                log.debug("[mcp-event] 스트림 쓰기 실패 (subscription={}): {}", stream.subscriptionId, e.toString());
            }
        }
    }

    private boolean send(Stream stream, String method, ObjectNode params) {
        params.putObject("_meta").set(META_SUBSCRIPTION_ID, stream.requestId);
        ObjectNode message = MAPPER.createObjectNode();
        message.put("jsonrpc", "2.0");
        message.put("method", method);
        message.set("params", params);
        stream.writingSince = System.currentTimeMillis();
        try {
            // JsonNode.toString() 은 Jackson 내부 mapper 라 WRITE_BIGDECIMAL_AS_PLAIN 이 안 걸린다.
            stream.emitter.send(SseEmitter.event().data(MAPPER.writeValueAsString(message), MediaType.APPLICATION_JSON));
            return true;
        } catch (Exception e) {
            // 쓰기 실패 = client 가 이미 떠났다. 닫을 것이 없다 — complete 를 부르면 컨테이너가 다시 던진다.
            if (remove(stream)) {
                log.info("[mcp-event] 스트림 회수 — client 이탈 (subscription={}, 활성 {}개)",
                        stream.subscriptionId, activeCount());
            }
            return false;
        } finally {
            stream.writingSince = 0;
        }
    }

    // 이미 빠진 스트림이면 false — 닫힘 log 를 스트림마다 한 번만 남기는 데 쓴다.
    private boolean remove(Stream stream) {
        AtomicBoolean removed = new AtomicBoolean();
        bySubscription.computeIfPresent(stream.subscriptionId, (k, streams) -> {
            removed.set(streams.remove(stream));
            return streams.isEmpty() ? null : streams;
        });
        return removed.get();
    }

    private static void completeQuietly(SseEmitter emitter) {
        try {
            emitter.complete();
        } catch (Exception ignored) {
            // 이미 끝난 응답이다.
        }
    }
}
