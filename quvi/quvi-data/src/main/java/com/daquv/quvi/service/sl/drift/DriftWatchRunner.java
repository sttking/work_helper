package com.daquv.quvi.service.sl.drift;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Drift Watch 를 언제 도는가 — 주기, 켠 직후의 첫 읽기, 가져오기·merge 뒤의 재판정({@link DriftRejudge})이 같은 lease 를 나눠
 * 쥔다(한 번에 하나, instance 를 넘어서도). 무엇을 하는지는 {@link DriftWatchService#scan}.
 *
 * <p>주기는 Universe 마다 마지막 바퀴로부터 잰다 — tick 은 instance 마다 돌아서, tick 마다 돌면 instance 수만큼 자주 읽고
 * "두 번 연속" 이 그만큼 빨리 찬다. 스위치가 켜진 뒤 아직 읽지 않은 Universe 는 주기와 상관없이 읽을 차례다.
 */
@Slf4j
@Component
public class DriftWatchRunner {

    static final Duration BUSY_RETRY = Duration.ofMinutes(1);

    private final SchedulerLockService lockService;
    private final InstanceIdProvider instanceIdProvider;
    private final DriftWatchService service;
    private final DriftWatchStore store;
    private final UniverseRepository universeRepository;
    private final long leaseSeconds;
    private final Duration interval;
    private final Duration tick;
    // 주기 밖의 일(켠 직후의 첫 읽기, 가져오기·merge 뒤의 재판정)이 도는 자리 — 부른 요청이 고객 DB 를 기다리지 않게.
    private final ScheduledExecutorService worker = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "drift-watch-now");
        t.setDaemon(true);
        return t;
    });

    public DriftWatchRunner(SchedulerLockService lockService, InstanceIdProvider instanceIdProvider,
                            DriftWatchService service, DriftWatchStore store, UniverseRepository universeRepository,
                            @Value("${quvi.sl.drift-watch.lease-seconds:3600}") long leaseSeconds,
                            @Value("${quvi.sl.drift-watch.interval-ms:86400000}") long intervalMs,
                            @Value("${quvi.sl.drift-watch.tick-ms:3600000}") long tickMs) {
        this.lockService = lockService;
        this.instanceIdProvider = instanceIdProvider;
        this.service = service;
        this.store = store;
        this.universeRepository = universeRepository;
        this.leaseSeconds = Math.max(60, leaseSeconds);
        this.interval = Duration.ofMillis(intervalMs);
        this.tick = Duration.ofMillis(tickMs);
    }

    /** 주기가 찬 Universe 를 돈다. lease 를 못 잡으면 이번 tick 은 건너뛴다. */
    public void runDue() {
        String instance = instanceIdProvider.get();
        if (!lockService.tryAcquire(SchedulerLock.LOCK_SL_DRIFT_WATCH, instance, leaseSeconds)) return;
        try {
            LocalDateTime now = LocalDateTime.now();
            Set<Long> writable = new HashSet<>(Universe.writableIds(universeRepository.findAll()));
            for (Map.Entry<Long, DriftWatchSettings> e : store.enabledUniverses().entrySet()) {
                if (!writable.contains(e.getKey())) continue;
                if (!due(store.state(e.getKey()).getLastRunAt(), e.getValue().turnedOnAt(), now)) continue;
                if (!lockService.tryRenew(SchedulerLock.LOCK_SL_DRIFT_WATCH, instance, leaseSeconds)) {
                    log.info("[sl-drift] lease 를 잃어 이번 tick 을 멈춘다 — 다른 instance 가 이어 돈다");
                    return;
                }
                try {
                    service.scan(e.getKey());
                } catch (RuntimeException ex) {
                    // Universe 하나의 실패가 나머지를 막지 않는다.
                    log.warn("[sl-drift] 감지 실패 (universeId={}): {}", e.getKey(), ex.toString());
                }
            }
        } finally {
            lockService.release(SchedulerLock.LOCK_SL_DRIFT_WATCH, instance);
        }
    }

    // tick 의 반만큼 일찍 받아 준다 — 딱 맞추면 tick 이 조금만 늦게 와도 한 주기를 통째로 건너뛴다.
    boolean due(LocalDateTime lastRunAt, LocalDateTime turnedOnAt, LocalDateTime now) {
        if (lastRunAt == null || (turnedOnAt != null && lastRunAt.isBefore(turnedOnAt))) return true;
        return !lastRunAt.plus(interval).minus(tick.dividedBy(2)).isAfter(now);
    }

    /**
     * 켠 직후의 첫 읽기 — 한 주기를 기다리지 않는다. lease 를 끝내 못 잡으면 다음 tick 이 받는다({@link #due} 가 켠 뒤 안 읽은
     * Universe 를 받는다).
     */
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT, fallbackExecution = true)
    public void onTurnedOn(DriftWatchTurnedOn event) {
        underLease("첫 읽기", event.universeId(), () -> service.scan(event.universeId()));
    }

    /**
     * 뒤에서 lease 를 쥐고 돈다. 다른 바퀴가 쥐고 있으면 {@link #BUSY_RETRY} 마다 다시 묻고, lease 한 번의 길이만큼 기다려도 못
     * 잡으면 그만둔다 — 그 바퀴가 이미 읽었거나, 다음 주기가 읽는다.
     */
    public void underLease(String what, Long universeId, Runnable task) {
        worker.execute(() -> attempt(what, universeId, task, 1));
    }

    private void attempt(String what, Long universeId, Runnable task, int n) {
        String instance = instanceIdProvider.get();
        if (!lockService.tryAcquire(SchedulerLock.LOCK_SL_DRIFT_WATCH, instance, leaseSeconds)) {
            if (n * BUSY_RETRY.toSeconds() < leaseSeconds) {
                worker.schedule(() -> attempt(what, universeId, task, n + 1), BUSY_RETRY.toSeconds(), TimeUnit.SECONDS);
            } else {
                log.info("[sl-drift] 다른 바퀴가 lease 를 놓지 않아 {} 를 주기에 맡긴다 (universeId={})", what, universeId);
            }
            return;
        }
        try {
            task.run();
        } catch (RuntimeException ex) {
            log.warn("[sl-drift] {} 실패 (universeId={}): {}", what, universeId, ex.toString());
        } finally {
            lockService.release(SchedulerLock.LOCK_SL_DRIFT_WATCH, instance);
        }
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
    }
}
