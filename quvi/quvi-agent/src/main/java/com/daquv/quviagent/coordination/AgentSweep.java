package com.daquv.quviagent.coordination;

import java.util.Comparator;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;

import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;

import lombok.extern.slf4j.Slf4j;

/**
 * 주기 정리 — 한 번만 돌아야 하는 일(끊긴 턴 기록, 만료한 턴 토큰·확인·신호, 늦은 인스턴스 행)을 Lease 를 쥔 프로세스 하나가
 * 돈다. 모든 인스턴스가 같은 주기로 시도하고, 못 쥔 쪽은 그냥 지나간다.
 *
 * <p>트랩: 정리의 판정은 인스턴스 행의 heartbeat 이므로 정리는 자기 행이 적힌 뒤에만 돈다({@link InstanceRegistry#join}).
 */
@Slf4j
public final class AgentSweep {

    static final String LEASE_KEY = "agent-sweep";

    private final LeaseService leases;
    private final InstanceRegistry registry;
    private final List<Sweeper> sweepers;
    private final long leaseSeconds;
    private final BooleanSupplier opensTurns;

    /** @param opensTurns 정리에는 턴을 이어 여는 일이 들어 있어, 새 턴을 여는 인스턴스만 돈다 */
    AgentSweep(LeaseService leases, InstanceRegistry registry, List<Sweeper> sweepers, long leaseSeconds,
               BooleanSupplier opensTurns) {
        this.opensTurns = opensTurns;
        this.leases = leases;
        this.registry = registry;
        this.sweepers = sweepers.stream().sorted(Comparator.comparingInt(Sweeper::order)).toList();
        this.leaseSeconds = leaseSeconds;
    }

    @Scheduled(initialDelayString = "${quvi.agent.coordination.sweep-ms:60000}",
            fixedDelayString = "${quvi.agent.coordination.sweep-ms:60000}")
    public void scheduled() {
        try {
            if (opensTurns.getAsBoolean()) {
                runOnce();
            }
        } catch (RuntimeException e) {
            log.warn("[sweep] 정리 실패 — 다음 차례에 다시: {}", e.toString());
        }
    }

    /** @return 이 호출이 lease 를 쥐고 돌았으면 true */
    public boolean runOnce() {
        return leases.runExclusive(LEASE_KEY, leaseSeconds, () -> {
            count("lease", leases::sweepExpired);
            count("instance", registry::deleteStale);
            for (Sweeper sweeper : sweepers) {
                count(sweeper.name(), sweeper::sweep);
            }
        });
    }

    /** 이름을 정해 준 배포는 뜨자마자 같은 이름의 이전 boot 가 하던 일을 끝낸다. */
    @EventListener(ApplicationReadyEvent.class)
    public void startup() {
        AgentInstance self = registry.self();
        if (!self.explicit()) {
            return;
        }
        for (Sweeper sweeper : sweepers) {
            try {
                int ended = sweeper.startup(self);
                if (ended > 0) {
                    log.info("[sweep] {} — 같은 이름({})의 이전 boot 가 하던 일 {}건을 끝냈다", sweeper.name(),
                            self.instanceId(), ended);
                }
            } catch (RuntimeException e) {
                log.warn("[sweep] {} 시작 정리 실패 — 시간 기반 스윕이 거둔다: {}", sweeper.name(), e.toString());
            }
        }
    }

    private static void count(String name, IntSupplier work) {
        try {
            int n = work.getAsInt();
            if (n > 0) {
                log.info("[sweep] {} {}건 정리", name, n);
            }
        } catch (RuntimeException e) {
            log.warn("[sweep] {} 실패 — 다음 차례에 다시: {}", name, e.toString());
        }
    }
}
