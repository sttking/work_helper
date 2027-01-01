package com.daquv.quviagent.trigger;

import java.time.Clock;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import lombok.extern.slf4j.Slf4j;

/**
 * Conversation Trigger 의 tick — 연 턴의 끝을 적고, 켜진 트리거마다 그 출처가 내놓은 사건을 발화한다. tick 하나의
 * 발화는 트리거를 모두 합해 {@code maxFiresPerTick} 개까지다.
 *
 * <p>tick 은 공유 스케줄러가 아니라 자기 스레드 하나에서 돈다 — 공유 스레드를 물면 정리({@code AgentSweep}) 같은 다른 주기 일이 선다.
 * 인스턴스가 여럿이면 이름 붙은 lease 하나를 쥔 쪽만 돌고, 그래도 겹친 발화는 발화 표의 유일 키가 하나로 줄인다.
 */
@Slf4j
final class TriggerScheduler {

    static final String LEASE_KEY = "trigger";

    /** 이름 붙은 lease 하나 — {@code LeaseService} 의 {@value #LEASE_KEY}. 인스턴스 협조가 꺼진 배포에서는 늘 쥔다. */
    interface Lease {

        Lease ALWAYS = new Lease() {
            @Override
            public boolean tryAcquire() {
                return true;
            }

            @Override
            public boolean tryRenew() {
                return true;
            }

            @Override
            public void release() {
            }
        };

        boolean tryAcquire();

        /** false 면 잃었다 — 다른 instance 가 이어 돈다. */
        boolean tryRenew();

        void release();
    }

    private final TriggerRecords records;
    private final Map<TriggerSourceKind, TriggerSource> sources;
    private final TriggerFiring firing;
    private final Lease lease;
    private final Clock clock;
    private final int maxFiresPerTick;
    private final long initialDelayMs;
    private final long tickIntervalMs;
    private ScheduledExecutorService worker;
    // 알림이 몰려도 앞당긴 tick 은 하나만 기다린다.
    private static final long WAKE_AFTER_MS = 1000;
    private final AtomicBoolean waking = new AtomicBoolean();
    // 라이선스가 서비스를 거절하거나 다른 인스턴스가 새 턴을 여는 동안 tick 을 건너뛴다 — 이 스레드는 @Scheduled 풀 밖이라 그 풀의 검사를 받지 않는다.
    private BooleanSupplier serving = () -> true;

    /** @param clock UTC — 저장된 시각이 모두 UTC 벽시계다 */
    TriggerScheduler(TriggerRecords records, Map<TriggerSourceKind, TriggerSource> sources, TriggerFiring firing,
                     Lease lease, Clock clock, int maxFiresPerTick, long initialDelayMs, long tickIntervalMs) {
        this.records = records;
        this.sources = sources;
        this.firing = firing;
        this.lease = lease;
        this.clock = clock;
        this.maxFiresPerTick = Math.max(1, maxFiresPerTick);
        this.initialDelayMs = initialDelayMs;
        this.tickIntervalMs = tickIntervalMs;
    }

    void onlyWhile(BooleanSupplier serving) {
        this.serving = serving;
        firing.onlyWhile(serving);
    }

    void start() {
        worker = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "trigger");
            t.setDaemon(true);
            return t;
        });
        worker.scheduleWithFixedDelay(this::tick, initialDelayMs, Math.max(1, tickIntervalMs), TimeUnit.MILLISECONDS);
        sources.values().forEach(source -> source.onDue(this::wake));
    }

    private void wake() {
        if (!waking.compareAndSet(false, true)) {
            return;
        }
        try {
            worker.schedule(() -> {
                waking.set(false);
                tick();
            }, WAKE_AFTER_MS, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException stopping) {
            waking.set(false);
        }
    }

    void stop() {
        if (worker != null) {
            worker.shutdownNow();
        }
        sources.values().forEach(TriggerSource::close);
    }

    private void tick() {
        try {
            if (serving.getAsBoolean()) {
                runTick();
            }
        } catch (Throwable e) {
            // tick 은 죽으면 안 된다 — 던지면 이 스레드의 다음 tick 이 다시 잡히지 않고, 그 정지는 아무 데도 보이지 않는다.
            log.error("[trigger] tick 실패", e);
        }
    }

    void runTick() {
        List<QuringTrigger> on = records.polled();
        sources.forEach((kind, source) -> source.watch(of(kind, on)));
        if (!lease.tryAcquire()) {
            return;
        }
        try {
            try {
                firing.settle();
                firing.serveQueues();
            } catch (RuntimeException e) {
                log.warn("[trigger] 연 턴의 끝을 적지 못했다 — 다음 tick 이 다시 본다: {}", e.toString());
            }
            int budget = pollAll(on.stream().filter(t -> t.getSourceKind() != TriggerSourceKind.MCP).toList(),
                    maxFiresPerTick);
            // 밖을 읽는 출처는 뒤다 — 느린 서버가 턴·시각의 발화를 늦추지 않는다.
            List<QuringTrigger> outside = of(TriggerSourceKind.MCP, on);
            if (budget > 0 && !outside.isEmpty()) {
                sources.get(TriggerSourceKind.MCP).prepare(outside, LocalDateTime.now(clock));
                pollAll(outside, budget);
            }
        } finally {
            lease.release();
        }
    }

    private static List<QuringTrigger> of(TriggerSourceKind kind, List<QuringTrigger> on) {
        return on.stream().filter(t -> t.getSourceKind() == kind).toList();
    }

    /** @return 남은 예산. lease 나 새 턴을 여는 자리를 잃었으면 0 */
    private int pollAll(List<QuringTrigger> triggers, int budget) {
        for (QuringTrigger trigger : triggers) {
            if (budget <= 0) {
                return 0;
            }
            try {
                int spent = poll(trigger, budget);
                if (spent < 0) {
                    log.info("[trigger] lease 나 새 턴을 여는 자리를 잃어 이번 tick 을 멈춘다 — 다른 instance 가 이어 돈다");
                    return 0;
                }
                budget -= spent;
            } catch (RuntimeException e) {
                // 한 트리거의 실패가 다른 트리거를 막지 않는다 — 자리를 옮기지 않았으니 다음 tick 에 다시 본다.
                log.warn("[trigger] 트리거 살피기 실패(triggerId={})", trigger.getTriggerId(), e);
            }
        }
        return budget;
    }

    /** @return 연(열려 한) 발화 수. lease 나 새 턴을 여는 자리를 잃었으면 -1 — 자리를 옮기지 않는다 */
    private int poll(QuringTrigger trigger, int budget) {
        TriggerSource source = sources.get(trigger.getSourceKind());
        LocalDateTime now = LocalDateTime.now(clock);
        TriggerSource.Polled polled = source.poll(trigger, now, budget);
        if (polled.failure() != null) {
            firing.readFailed(trigger, polled);
            return 0;
        }
        int spent = 0;
        String cursor = null;
        String last = null;
        for (TriggerSource.TriggerEvent event : polled.events()) {
            // 커서가 같은 item 들은 한 덩이다 — 가운데서 잘리면 그 앞에 두고, 다음 읽기에서 이미 연 것은 발화 표가 거른다.
            if (last != null && !last.equals(event.cursor())) {
                cursor = last;
            }
            if (spent >= budget) {
                records.advance(trigger, new TriggerSource.Polled(List.of(), null, now, true, null),
                        cursor, now);
                return spent;
            }
            last = event.cursor();
            // 연장은 발화 앞이다 — 인계한 instance 와 같은 사건을 함께 열지 않게.
            if (!lease.tryRenew() || !serving.getAsBoolean()) {
                return -1;
            }
            TriggerFiring.Fired fired = firing.fire(trigger, event);
            // 남은 사건도 옛 설정의 것이다 — 자리도 켜짐도 주인이 둔 그대로 둔다.
            if (fired.outcome() == TriggerFiring.Outcome.LAPSED) {
                return spent;
            }
            // 예산은 여는 턴의 것이다 — 끝났다는 사건은 턴을 열지 않는다.
            if (fired.outcome() != TriggerFiring.Outcome.ALREADY && fired.outcome() != TriggerFiring.Outcome.ENDED) {
                spent++;
            }
            // 잇따른 실패로 꺼졌으면 남은 사건을 열지 않는다 — 다시 켤 때 자리를 지금에 둔다.
            if (fired.outcome() != TriggerFiring.Outcome.STARTED && fired.outcome() != TriggerFiring.Outcome.ALREADY
                    && records.find(trigger.getTriggerId()).map(t -> !t.on()).orElse(true)) {
                return spent;
            }
        }
        records.advance(trigger, polled, last, now);
        // 한 번은 시작했든 실패했든 다시 시도하지 않는다 — 시각이 왔으면 끈다.
        if (trigger.getSourceKind() == TriggerSourceKind.ONCE && !polled.events().isEmpty()) {
            records.switchOff(trigger, "its one time came and it ran", LocalDateTime.now(clock));
        }
        return spent;
    }
}
