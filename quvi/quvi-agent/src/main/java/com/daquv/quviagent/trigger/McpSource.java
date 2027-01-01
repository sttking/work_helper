package com.daquv.quviagent.trigger;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

import com.daquv.quviagent.mcp.McpToolSpec;
import com.daquv.quviagent.support.JsonMappers;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.extern.slf4j.Slf4j;

/**
 * 주인이 붙인 MCP Server 가 내는 item — 서버가 구독을 내놓고 트리거가 자원을 대면 알림이 올 때마다 그 자원을, 아니면 저장한 호출을 정한
 * 간격마다 주인으로 읽는다. 커서 뒤의 item 만 사건이고, 읽지 못한 것은 사건이 없는 것과 다르다({@link Polled#failure}).
 *
 * <p>서버는 느릴 수 있다 — 읽기는 풀에서 나란히 하고 {@value #WAIT_SECONDS}초까지만 기다린다. 한 서버가 다른 트리거를 세우지 않는다. 그
 * 안에 차례가 오지 않은 읽기는 실패가 아니다 — 다음 tick 에 먼저 읽는다.
 */
@Slf4j
final class McpSource implements TriggerSource {

    static final int WAIT_SECONDS = 90;
    private static final int THREADS = 8;
    private static final String SUBSCRIPTION_FAILED = "the subscription failed: ";

    /** 읽은 것이나 읽지 못한 까닭 — 둘 가운데 하나만 있다. */
    private record Read(JsonNode body, String failure) {
    }

    private record Item(JsonNode body, JsonNode cursor) {
    }

    private final SourceServers servers;
    private final SourceSubscriptions subscriptions;
    private final Duration wait;
    private final Map<Long, Read> prepared = new ConcurrentHashMap<>();
    // 차례가 오지 않은 읽기의 트리거, 기다린 차례대로 — 답 없는 서버의 트리거가 늘 앞에 서면 뒤의 것은 끝내 읽히지 않는다.
    private volatile List<Long> waiting = List.of();
    // 구독은 읽기와 다른 풀에서 연다 — 답 없는 서버의 구독이 다른 트리거의 읽기를 세우지 않는다.
    private final ThreadPoolExecutor readers = pool("trigger-read");
    private final ThreadPoolExecutor openers = pool("trigger-subscribe");

    McpSource(SourceServers servers, SourceSubscriptions subscriptions) {
        this(servers, subscriptions, Duration.ofSeconds(WAIT_SECONDS));
    }

    /** @param wait 한 tick 이 읽기를 모두 합해 기다리는 시간 */
    McpSource(SourceServers servers, SourceSubscriptions subscriptions, Duration wait) {
        this.servers = servers;
        this.subscriptions = subscriptions;
        this.wait = wait;
    }

    private static ThreadPoolExecutor pool(String name) {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(THREADS, THREADS, 60, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(), r -> {
                    Thread t = new Thread(r, name);
                    t.setDaemon(true);
                    return t;
                });
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    @Override
    public TriggerSourceKind kind() {
        return TriggerSourceKind.MCP;
    }

    @Override
    public void onDue(Runnable wake) {
        subscriptions.onDue(wake);
    }

    @Override
    public void close() {
        subscriptions.closeAll();
        readers.shutdownNow();
        openers.shutdownNow();
    }

    /** 사람이 확인하기 전에 — 서버에 물어 이 설정으로 읽을 수 있는지까지 본다. */
    @Override
    public void check(QuringTrigger candidate) {
        McpSettings s = candidate.mcp();
        String owner = candidate.getOwnerId();
        try {
            if (s.tool() != null) {
                McpToolSpec tool = servers.tools(owner, s.server()).stream().filter(t -> t.name().equals(s.tool()))
                        .findFirst().orElseThrow(() -> TriggerRefused.invalid("the MCP Server " + s.server()
                                + " lists no tool " + s.tool()));
                // 저장한 호출은 사람 없이 되풀이된다 — 바꾸는 도구라고 서버가 밝혔으면 읽기로 쓰지 않는다.
                if (Boolean.FALSE.equals(tool.readOnly())) {
                    throw TriggerRefused.invalid("the tool " + s.tool() + " says it changes things (readOnlyHint false); "
                            + "a stored call only reads");
                }
            } else if (!servers.offersSubscription(owner, s.server())) {
                throw TriggerRefused.invalid("the MCP Server " + s.server() + " offers no resource subscription; give a "
                        + "tool to call as well");
            }
            items(candidate, readNow(candidate, null));
        } catch (SourceServers.Unreadable e) {
            throw TriggerRefused.invalid("the source could not be read: " + e.getMessage());
        }
    }

    // 지금 있는 것을 한 번 읽어 커서를 그 끝에 둔다 — 켜기 전의 item 은 사건이 아니다.
    @Override
    public void arm(QuringTrigger trigger, LocalDateTime now) {
        JsonNode cursor = parse(trigger.getCursorValue());
        try {
            List<Item> items = items(trigger, readNow(trigger, cursor));
            if (!items.isEmpty()) {
                List<Item> sorted = after(null, items);
                trigger.setCursorValue(text(sorted.get(sorted.size() - 1).cursor()));
            }
        } catch (SourceServers.Unreadable e) {
            throw TriggerRefused.invalid("the source could not be read: " + e.getMessage());
        }
        trigger.setLastReadAt(now);
        trigger.setReadError(null);
        trigger.setReadErrorAt(null);
        trigger.setReadFailureCount(0);
        trigger.setNextFireAt(nextRead(trigger, now));
    }

    @Override
    public void watch(List<QuringTrigger> on) {
        subscriptions.keep(on, openers);
    }

    @Override
    public void prepare(List<QuringTrigger> on, LocalDateTime now) {
        // 지난 tick 이 읽어 두고 예산이 다해 살피지 못한 것과 차례가 오지 않아 못 읽은 것도 읽는다 — 그 tick 이 알림을 이미 내렸다.
        List<QuringTrigger> due = on.stream().filter(t -> due(t, now) | prepared.containsKey(t.getTriggerId())
                        | waiting.contains(t.getTriggerId()))
                .collect(Collectors.toCollection(ArrayList::new));
        prepared.clear();
        // 서지 못한 구독은 읽기 하나의 실패다 — 이미 다시 여는 중이어도 여기서 센다.
        for (QuringTrigger t : on) {
            String failure = t.getResourceUri() == null ? null : subscriptions.takeFailure(t.getTriggerId());
            if (failure != null) {
                due.remove(t);
                prepared.put(t.getTriggerId(), new Read(null, SUBSCRIPTION_FAILED + failure));
            }
        }
        due.sort(Comparator.comparingInt(t -> {
            int turn = waiting.indexOf(t.getTriggerId());
            return turn < 0 ? Integer.MAX_VALUE : turn;
        }));
        waiting = readAll(due);
    }

    @Override
    public Polled poll(QuringTrigger trigger, LocalDateTime now, int budget) {
        Read read = prepared.remove(trigger.getTriggerId());
        if (read == null) {
            return Polled.NOTHING;
        }
        // 구독이면 다음 알림이 없을 수 있다 — 못 읽은 것은 알림을 기다리지 않고 다음 tick 에 다시 읽는다.
        LocalDateTime retry = subscribed(trigger) ? now.plusMinutes(1) : nextRead(trigger, now);
        if (read.failure() != null) {
            return Polled.failed(read.failure(), retry);
        }
        List<TriggerEvent> events = new ArrayList<>();
        try {
            for (Item item : after(parse(trigger.getCursorValue()), items(trigger, read.body()))) {
                events.add(new TriggerEvent(ItemPaths.sha256(ItemPaths.canonical(item.body())), item.body(),
                        TriggerMessages.itemBlock(trigger.getSourceServer(), item.body().toString()), null,
                        text(item.cursor())));
            }
        } catch (SourceServers.Unreadable e) {
            return Polled.failed(e.getMessage(), retry);
        }
        return Polled.read(events, nextRead(trigger, now));
    }

    private boolean due(QuringTrigger t, LocalDateTime now) {
        boolean timeCame = t.getNextFireAt() == null || !t.getNextFireAt().isAfter(now);
        if (t.getResourceUri() == null) {
            return timeCame;
        }
        SourceSubscriptions.State state = subscriptions.state(t.getTriggerId());
        if (state == null) {
            return false;
        }
        return switch (state) {
            // 예산에서 잘린 읽기는 알림 없이도 다음 tick 에 잇는다(next_fire_at).
            case SUBSCRIBED -> subscriptions.takeDue(t.getTriggerId()) || t.getNextFireAt() != null && timeCame;
            case NOT_OFFERED -> timeCame;
            case FAILED -> false;
        };
    }

    private JsonNode read(QuringTrigger t, JsonNode cursor) {
        SourceSubscriptions.State state = subscriptions.state(t.getTriggerId());
        if (state == SourceSubscriptions.State.FAILED) {
            throw new SourceServers.Unreadable(SUBSCRIPTION_FAILED + subscriptions.reason(t.getTriggerId()));
        }
        return read(t, cursor, state);
    }

    // 저장하려는 설정으로 읽는다 — 쥔 구독은 고치기 전 설정의 것일 수 있어 그 형편을 보지 않고 서버에 묻는다.
    private JsonNode readNow(QuringTrigger t, JsonNode cursor) {
        return read(t, cursor, null);
    }

    /** @param state 쥔 구독의 형편. 모르면 null — 서버에 묻는다 */
    private JsonNode read(QuringTrigger t, JsonNode cursor, SourceSubscriptions.State state) {
        McpSettings s = t.mcp();
        if (s.resource() != null) {
            boolean subscribed = state == null ? servers.offersSubscription(t.getOwnerId(), s.server())
                    : state == SourceSubscriptions.State.SUBSCRIBED;
            if (subscribed) {
                return servers.resource(t.getOwnerId(), s.server(), s.resource());
            }
            if (s.tool() == null) {
                throw new SourceServers.Unreadable("the MCP Server " + s.server()
                        + " no longer offers resource subscription, and the trigger has no tool to call");
            }
        }
        return servers.call(t.getOwnerId(), t.getUniverseId(), s, cursor);
    }

    private boolean subscribed(QuringTrigger t) {
        return t.getResourceUri() != null
                && subscriptions.state(t.getTriggerId()) != SourceSubscriptions.State.NOT_OFFERED;
    }

    private LocalDateTime nextRead(QuringTrigger t, LocalDateTime now) {
        return subscribed(t) || t.getPollMinutes() == null ? null : now.plusMinutes(t.getPollMinutes());
    }

    private static List<Item> items(QuringTrigger t, JsonNode body) {
        JsonNode found = body.at(t.getItemsPath());
        if (!found.isContainerNode()) {
            throw new SourceServers.Unreadable("there is no array or object at the items path '" + t.getItemsPath() + "'");
        }
        List<Item> items = new ArrayList<>();
        for (JsonNode each : found.isArray() ? found : List.of(found)) {
            if (!each.isObject()) {
                throw new SourceServers.Unreadable("an element at the items path '" + t.getItemsPath()
                        + "' is not an object");
            }
            JsonNode cursor = ItemPaths.at(each, t.getCursorPath());
            if (cursor == null || !cursor.isValueNode() || text(cursor).length() > TriggerService.MAX_CURSOR) {
                throw new SourceServers.Unreadable("an item has no usable value at the cursor path '" + t.getCursorPath()
                        + "'");
            }
            items.add(new Item(each, cursor));
        }
        return items;
    }

    /** 커서 뒤의 것만, 오래된 것부터. 커서가 null 이면 모두다. */
    private static List<Item> after(JsonNode cursor, List<Item> items) {
        List<JsonNode> values = items.stream().map(Item::cursor).collect(Collectors.toList());
        if (cursor != null) {
            values.add(cursor);
        }
        Comparator<JsonNode> order = CursorOrder.of(values);
        return items.stream().filter(i -> cursor == null || order.compare(i.cursor(), cursor) > 0)
                .sorted(Comparator.comparing(Item::cursor, order)).toList();
    }

    private static String text(JsonNode cursor) {
        return cursor.toString();
    }

    private static JsonNode parse(String cursor) {
        try {
            return cursor == null ? null : JsonMappers.DEFAULT.readTree(cursor);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("the stored cursor is not JSON", e);
        }
    }

    /** @return 이번에 읽지 못했으나 서버의 탓이라 할 수 없는 트리거 — 다음 tick 에 먼저 읽을 차례대로 */
    private List<Long> readAll(List<QuringTrigger> due) {
        List<Reading> readings = due.stream().map(Reading::new).toList();
        List<Future<JsonNode>> answers;
        try {
            answers = readers.invokeAll(readings, wait.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return due.stream().map(QuringTrigger::getTriggerId).toList();
        }
        long ended = System.nanoTime();
        List<Long> unread = new ArrayList<>();
        for (int i = 0; i < readings.size(); i++) {
            Reading reading = readings.get(i);
            Read read = outcome(reading, answers.get(i), ended);
            if (read == null) {
                unread.add(reading.trigger.getTriggerId());
            } else {
                prepared.put(reading.trigger.getTriggerId(), read);
            }
        }
        return unread;
    }

    /** @return 시작하지 못했거나 늦게 시작해 서버가 답할 시간을 다 갖지 못했으면 null */
    private Read outcome(Reading reading, Future<JsonNode> answer, long ended) {
        if (answer.isCancelled()) {
            Long began = reading.began;
            Duration had = began == null ? Duration.ZERO : Duration.ofNanos(ended - began);
            return had.compareTo(wait.multipliedBy(2).dividedBy(3)) < 0 ? null
                    : new Read(null, "the server did not answer within "
                            + Math.round(had.toMillis() / 1000.0) + " seconds");
        }
        try {
            return new Read(answer.get(), null);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof SourceServers.Unreadable unreadable) {
                return new Read(null, unreadable.getMessage());
            }
            log.warn("[trigger] 출처를 읽다 quring 안에서 실패했다: triggerId={}", reading.trigger.getTriggerId(),
                    e.getCause());
            return new Read(null, "an internal error stopped the read of the source: " + OpenFailure.reason(e.getCause()));
        }
    }

    private final class Reading implements Callable<JsonNode> {
        private final QuringTrigger trigger;
        /** {@link System#nanoTime}. 아직 시작하지 않았으면 null */
        private volatile Long began;

        Reading(QuringTrigger trigger) {
            this.trigger = trigger;
        }

        @Override
        public JsonNode call() {
            began = System.nanoTime();
            return read(trigger, parse(trigger.getCursorValue()));
        }
    }
}
