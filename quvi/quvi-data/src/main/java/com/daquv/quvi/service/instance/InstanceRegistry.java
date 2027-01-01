package com.daquv.quvi.service.instance;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.RegisteredInstance;
import com.daquv.quvi.repository.RegisteredInstanceRepository;

import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;

/**
 * 살아 있는 quvi process 의 목록 — {@code quvi_instance}. transport 와 무관하게 늘 돈다.
 *
 * <p>heartbeat 마다 자기 행의 {@code seen_at} 을 DB 시각으로 늘리고, 한도 넘게 늦은 행을 지우며 그 process 의 소유 기록을
 * {@link Departure} 들에게 거두게 한다. 지우기는 "아직도 늦었다" 조건부라 그 사이 되살아난 process 는 지워지지 않고, 여럿이 같은
 * 죽음을 보아도 거두는 쪽은 하나다. 1대 배포의 비용은 heartbeat 마다 짧은 문장 셋이다.
 */
@Slf4j
@Service
public class InstanceRegistry {

    /** 죽은 process 의 소유 기록을 거두는 쪽 — 그 process 의 키 하나로 지운다. */
    public interface Departure {

        void departed(String instanceId, String bootId);

        /** 등록된 어느 process 의 것도 아닌 행을 지운다 — 거둠과 엇갈려 늦게 들어온 행까지. */
        void sweepUnregistered();
    }

    // 엇갈린 거둠까지 덮는 정리는 드물어도 된다 — heartbeat 40번(기본 10분)에 한 번.
    private static final int SWEEP_EVERY_BEATS = 40;

    private final RegisteredInstanceRepository repository;
    private final InstanceIdProvider instance;
    private final ObjectProvider<Departure> departureProvider;
    // 처음 쓸 때 한 번 푼다 — 종료 중에는 먼저 소멸한 bean 을 다시 찾을 수 없어 그때 풀면 실패한다.
    private volatile List<Departure> departures;
    private final TransactionTemplate transaction;
    private final boolean enabled;
    private final long staleSeconds;

    private final AtomicInteger rejoins = new AtomicInteger();
    private volatile long live = 1;
    // beatOnce 안에서만 쓴다(synchronized).
    private boolean joined;
    private int beats;

    public InstanceRegistry(RegisteredInstanceRepository repository,
                            InstanceIdProvider instance,
                            ObjectProvider<Departure> departures,
                            PlatformTransactionManager transactionManager,
                            @Value("${quvi.instance.registry.enabled:true}") boolean enabled,
                            // 옛 SSE relay 의 키를 그대로 읽는다 — 배포가 그 이름으로 정해 두었을 수 있다.
                            @Value("${quvi.instance.stale-ms:${app.quvibot.sse.relay.stale-ms:90000}}") long staleMs) {
        this.repository = repository;
        this.instance = instance;
        this.departureProvider = departures;
        this.transaction = new TransactionTemplate(transactionManager);
        this.enabled = enabled;
        this.staleSeconds = Math.max(1, staleMs / 1000);
    }

    /** 마지막 heartbeat 때 살아 있던 process 수(이 process 포함). 꺼져 있으면 1. */
    public long liveCount() {
        return live;
    }

    /** 이 process 의 행이 지워졌다가 다시 적힌 횟수 — 늘었으면 그 사이 다른 인스턴스가 이 process 의 소유 기록을 거뒀을 수 있다. */
    public int rejoins() {
        return rejoins.get();
    }

    public boolean isLive(String instanceId, String bootId) {
        if (!enabled) {
            return instance.get().equals(instanceId) && instance.bootId().equals(bootId);
        }
        return Boolean.TRUE.equals(transaction.execute(s -> repository.isLive(instanceId, bootId, staleSeconds)));
    }

    /** 아직 한 번도 적지 않았으면 지금 적는다 — 기동 직후 첫 heartbeat 를 기다리지 않고 다중화 여부를 알아야 하는 쪽이 부른다. */
    public synchronized void ensureJoined() {
        if (enabled && !joined) {
            beatOnce();
        }
    }

    @Scheduled(fixedDelayString = "${quvi.instance.heartbeat-ms:${app.quvibot.sse.heartbeat-ms:15000}}")
    public void heartbeat() {
        if (!enabled) return;
        try {
            beatOnce();
        } catch (RuntimeException e) {
            log.warn("[instance] heartbeat 실패 — 다음 차례에 다시: {}", e.toString());
        }
    }

    synchronized void beatOnce() {
        String me = instance.get();
        String boot = instance.bootId();
        Integer touched = transaction.execute(s -> repository.touch(me, boot));
        if (touched == null || touched == 0) {
            try {
                transaction.executeWithoutResult(s -> repository.insert(me, boot));
            } catch (DataIntegrityViolationException raced) {
                // 같은 쌍은 이 process 뿐이다 — 앞 touch 와 이 insert 사이에 다른 스레드가 적었다.
            }
            if (joined) {
                // 늦은 heartbeat 를 다른 인스턴스가 죽음으로 읽고 이 process 의 소유 기록을 거뒀을 수 있다.
                log.warn("[instance] 생존 기록이 지워져 있었다 — 다시 적는다 (instance={}, boot={})", me, boot);
                rejoins.incrementAndGet();
            }
        }
        joined = true;
        departures(); // 종료 때 쓸 목록을 살아 있는 동안 풀어 둔다.

        List<RegisteredInstance> stale = transaction.execute(s -> repository.findStale(staleSeconds));
        if (stale != null) {
            for (RegisteredInstance dead : stale) {
                Integer removed = transaction.execute(
                        s -> repository.deleteIfStale(dead.getInstanceId(), dead.getBootId(), staleSeconds));
                if (removed != null && removed == 1) {
                    log.info("[instance] 죽은 process 정리 — instance={}, boot={}, 마지막 생존={}",
                            dead.getInstanceId(), dead.getBootId(), dead.getSeenAt());
                    departures().forEach(d -> d.departed(dead.getInstanceId(), dead.getBootId()));
                }
            }
        }

        Long count = transaction.execute(s -> repository.countLive(staleSeconds));
        long now = count == null ? 1 : Math.max(1, count);
        if ((now > 1) != (live > 1)) {
            log.info("[instance] 살아 있는 process {}대", now);
        }
        live = now;

        if (++beats % SWEEP_EVERY_BEATS == 0) {
            departures().forEach(Departure::sweepUnregistered);
        }
    }

    private List<Departure> departures() {
        List<Departure> resolved = departures;
        if (resolved == null) {
            resolved = departureProvider.orderedStream().toList();
            departures = resolved;
        }
        return resolved;
    }

    /** 정상 종료 — 남은 인스턴스가 stale 한도를 기다리지 않고 바로 이 process 를 빼고 센다. */
    @PreDestroy
    public void leave() {
        if (!enabled) return;
        String me = instance.get();
        String boot = instance.bootId();
        try {
            transaction.executeWithoutResult(s -> repository.deleteOne(me, boot));
            departures().forEach(d -> d.departed(me, boot));
        } catch (RuntimeException e) {
            log.warn("[instance] 종료 시 생존 기록 삭제 실패 — 다른 인스턴스가 stale 한도 뒤에 거둔다: {}", e.toString());
        }
    }
}
