package com.daquv.quviagent.trigger;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;

import com.daquv.quviagent.mcp.McpClient;
import lombok.extern.slf4j.Slf4j;

/**
 * 이 인스턴스가 쥔 자원 구독 — 켜진 트리거마다 하나. 인스턴스마다 모두 구독한다: 한쪽이 멈춰도 다른 쪽이 듣고, 둘 다 들은 사건은 발화 표가
 * 하나로 줄인다. 구독이 서거나 알림이 오면 그 트리거를 읽을 차례로 두고 {@code wake} 를 부른다.
 */
@Slf4j
final class SourceSubscriptions {

    // 연결이 소리 없이 죽으면 알림이 오지 않을 뿐이라 알 길이 없다 — 이만큼 지난 구독은 새로 맺고, 맺을 때의 읽기가 놓친 것을 줍는다.
    static final Duration RENEW_AFTER = Duration.ofMinutes(30);
    static final Duration RETRY_AFTER = Duration.ofSeconds(50);

    enum State {
        SUBSCRIBED,
        /** 서버가 구독을 내놓지 않는다 — 저장한 호출로 읽는다. */
        NOT_OFFERED,
        FAILED
    }

    private record Key(String owner, String server, String resource) {
    }

    private static final class Held {
        private final Key key;
        private final Instant since;
        private volatile State state;
        private volatile String reason;
        private volatile McpClient.Subscription subscription;
        private volatile boolean due;
        // 아직 세지 않은 실패의 까닭 — 다시 여는 구독이 이어받는다. 서지 못한 구독은 다음 tick 보다 먼저 거둬질 수 있다.
        private final AtomicReference<String> untold;

        Held(Key key, Instant since, String untold) {
            this.key = key;
            this.since = since;
            this.untold = new AtomicReference<>(untold);
        }
    }

    private final SourceServers servers;
    private final Clock clock;
    private final Map<Long, Held> held = new ConcurrentHashMap<>();
    private volatile Runnable wake = () -> {
    };

    SourceSubscriptions(SourceServers servers, Clock clock) {
        this.servers = servers;
        this.clock = clock;
    }

    /** @param wake 읽을 것이 생겼다 — 연결의 스레드에서 불린다. 막지 않는다 */
    void onDue(Runnable wake) {
        this.wake = wake;
    }

    /**
     * 켜진 트리거의 구독만 남기고 없는 것을 연다 — 꺼지거나 지우거나 설정이 바뀐 것과 오래된 것은 닫는다. 서버의 답은 기다리지 않는다: 서면
     * {@code wake} 를 부르고, 서지 못한 것은 {@link #RETRY_AFTER} 뒤에 다시 연다.
     */
    void keep(List<QuringTrigger> on, Executor opener) {
        Map<Long, Key> wanted = new HashMap<>();
        on.stream().filter(t -> t.getResourceUri() != null).forEach(t -> wanted.put(t.getTriggerId(), key(t)));
        Instant now = clock.instant();
        Map<Long, String> untold = new HashMap<>();
        for (Long id : Set.copyOf(held.keySet())) {
            Held h = held.get(id);
            if (h == null) {
                continue;
            }
            if (!h.key.equals(wanted.get(id)) || h.since.plus(h.state == State.FAILED ? RETRY_AFTER : RENEW_AFTER)
                    .isBefore(now)) {
                drop(id, h);
                String failure = h.untold.get();
                if (failure != null && h.key.equals(wanted.get(id))) {
                    untold.put(id, failure);
                }
            }
        }
        wanted.forEach((id, key) -> {
            Held h = new Held(key, now, untold.get(id));
            if (held.putIfAbsent(id, h) == null) {
                opener.execute(() -> open(id, h));
            }
        });
    }

    private void open(Long id, Held h) {
        try {
            McpClient.Subscription made = servers.subscribe(h.key.owner(), h.key.server(), h.key.resource(),
                    new McpClient.Updates() {
                        @Override
                        public void updated() {
                            h.due = true;
                            wake.run();
                        }

                        @Override
                        public void closed(String reason) {
                            // 다음 tick 이 다시 맺는다 — 여기서 깨우면 맺자마자 끊는 서버와 쉼 없이 돈다.
                            log.info("[trigger] 자원 구독이 끊겼다: triggerId={}: {}", id, reason);
                            held.remove(id, h);
                        }
                    });
            h.untold.set(null);
            if (made == null) {
                h.state = State.NOT_OFFERED;
                wake.run();
                return;
            }
            h.subscription = made;
            h.due = true;
            h.state = State.SUBSCRIBED;
            // 여는 사이 트리거가 꺼져 거둬졌으면 이 연결을 쥔 곳이 없다.
            if (held.get(id) != h) {
                made.close();
                return;
            }
            wake.run();
        } catch (RuntimeException e) {
            h.reason = e.getMessage();
            h.untold.set(e.getMessage());
            h.state = State.FAILED;
        }
    }

    /** @return 이 인스턴스가 아직 답을 모르면 null */
    State state(long triggerId) {
        Held h = held.get(triggerId);
        return h == null ? null : h.state;
    }

    String reason(long triggerId) {
        Held h = held.get(triggerId);
        return h == null ? null : h.reason;
    }

    /** 서지 못한 구독 하나의 까닭을 한 번만 준다 — 앞당긴 tick 이 같은 실패를 거듭 세지 않게. 없으면 null */
    String takeFailure(long triggerId) {
        Held h = held.get(triggerId);
        return h == null ? null : h.untold.getAndSet(null);
    }

    /** 읽을 차례인가를 보고 내린다 — 읽는 동안 온 알림은 다시 세워져 다음에 읽힌다. */
    boolean takeDue(long triggerId) {
        Held h = held.get(triggerId);
        if (h == null || !h.due) {
            return false;
        }
        h.due = false;
        return true;
    }

    void closeAll() {
        held.forEach(this::drop);
    }

    private void drop(Long id, Held h) {
        held.remove(id, h);
        McpClient.Subscription subscription = h.subscription;
        if (subscription != null) {
            subscription.close();
        }
    }

    private static Key key(QuringTrigger t) {
        return new Key(t.getOwnerId(), t.getSourceServer(), t.getResourceUri());
    }
}
