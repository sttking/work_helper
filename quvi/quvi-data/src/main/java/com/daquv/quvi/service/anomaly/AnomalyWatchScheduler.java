package com.daquv.quvi.service.anomaly;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.SchedulerLock;
import com.daquv.quvi.entity.Universe;
import com.daquv.quvi.repository.UniverseRepository;
import com.daquv.quvi.service.scheduler.OwnThreadTick;
import com.daquv.quvi.service.scheduler.SchedulerLockService;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 비정상 조회 점검 tick — Universe 마다 {@link AnomalyWatchService#scan} 을 돈다. 한 번에 한 instance 만 돈다(DB sentinel lease).
 * 점검은 읽기와 탐지 기록뿐이고 LLM 을 부르지 않는다.
 */
@Slf4j
@Component
public class AnomalyWatchScheduler {

    private final UniverseRepository universeRepository;
    private final SchedulerLockService lockService;
    private final InstanceIdProvider instanceIdProvider;
    private final AnomalyWatchService service;
    private final boolean enabled;
    private final long leaseSeconds;
    private final OwnThreadTick thread = new OwnThreadTick("anomaly-watch");

    public AnomalyWatchScheduler(UniverseRepository universeRepository, SchedulerLockService lockService,
                                 InstanceIdProvider instanceIdProvider, AnomalyWatchService service,
                                 @Value("${quvi.anomaly-watch.enabled:true}") boolean enabled,
                                 @Value("${quvi.anomaly-watch.lease-seconds:300}") long leaseSeconds) {
        this.universeRepository = universeRepository;
        this.lockService = lockService;
        this.instanceIdProvider = instanceIdProvider;
        this.service = service;
        this.enabled = enabled;
        this.leaseSeconds = Math.max(60, leaseSeconds);
    }

    @Scheduled(fixedDelayString = "${quvi.anomaly-watch.interval-ms:600000}",
            initialDelayString = "${quvi.anomaly-watch.interval-ms:600000}")
    public void tick() {
        if (!enabled) return;
        thread.submit(this::runTick);
    }

    @PreDestroy
    void shutdown() {
        thread.close();
    }

    void runTick() {
        String instance = instanceIdProvider.get();
        if (!lockService.tryAcquire(SchedulerLock.LOCK_ANOMALY_WATCH, instance, leaseSeconds)) {
            return; // 다른 instance 가 이번 tick 을 돌고 있다.
        }
        try {
            for (Long universeId : Universe.writableIds(universeRepository.findAll())) {
                if (!lockService.tryRenew(SchedulerLock.LOCK_ANOMALY_WATCH, instance, leaseSeconds)) {
                    log.info("[anomaly-watch] lease 를 잃어 이번 tick 을 멈춘다 — 다른 instance 가 이어 돈다");
                    return;
                }
                try {
                    service.scan(universeId);
                } catch (RuntimeException e) {
                    // Universe 하나의 실패가 나머지 점검을 막지 않는다.
                    log.warn("[anomaly-watch] 점검 실패 (universeId={}): {}", universeId, e.toString());
                }
            }
        } catch (RuntimeException e) {
            // tick 은 죽으면 안 된다 — 스케줄이 멈추면 그 정지가 어디에도 안 보인다.
            log.error("[anomaly-watch] tick 실패", e);
        } finally {
            lockService.release(SchedulerLock.LOCK_ANOMALY_WATCH, instance);
        }
    }
}
