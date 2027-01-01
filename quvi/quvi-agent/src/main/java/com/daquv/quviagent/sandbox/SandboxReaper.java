package com.daquv.quviagent.sandbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * 컨테이너의 주기 정리 — 모든 인스턴스가 자기 것에 대해 돈다. 한 인스턴스만 도는 {@code agent-sweep} 의 Lease 에 얹지 않는 것은
 * 컨테이너가 만든 인스턴스의 docker 에 있어서 다른 인스턴스는 거두지 못하기 때문이다.
 */
final class SandboxReaper {

    private static final Logger log = LoggerFactory.getLogger(SandboxReaper.class);

    private final ContainerExecutor executor;

    SandboxReaper(ContainerExecutor executor) {
        this.executor = executor;
    }

    @Scheduled(initialDelayString = "${quvi.agent.sandbox.keep-ms:60000}",
            fixedDelayString = "${quvi.agent.sandbox.keep-ms:60000}")
    void keepBusy() {
        executor.keepBusy();
    }

    @Scheduled(initialDelayString = "${quvi.agent.sandbox.reap-ms:300000}",
            fixedDelayString = "${quvi.agent.sandbox.reap-ms:300000}")
    void scheduled() {
        try {
            int changed = executor.reap();
            if (changed > 0) {
                log.info("[sandbox] 정리: 컨테이너 {}개를 멈추거나 지웠다", changed);
            }
        } catch (RuntimeException e) {
            log.warn("[sandbox] 정리 실패 — 다음 차례에 다시: {}", e.toString());
        }
    }
}
