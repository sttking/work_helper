package com.daquv.quvi.service.sl.branch;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 운영자가 정한 규칙으로 방치된 branch 를 닫는다. 규칙이 없는 범위는 건드리지 않으므로 규칙을 쓰기 전에는 아무 일도 없다.
 *
 * <p>인스턴스가 둘이어도 lease 를 잡지 않는다 — 닫는 조건을 DB 가 다시 재서 같은 branch 를 두 번 닫을 수 없다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class BranchAutoCloseScheduler {

    private final SlBranchIdleService idleService;

    @Scheduled(fixedRateString = "${quvi.branch.auto-close.interval-ms:86400000}",
            initialDelayString = "${quvi.branch.auto-close.initial-delay-ms:1800000}")
    public void sweep() {
        try {
            idleService.sweepAll();
        } catch (Exception e) {
            log.warn("[branch-auto-close] 정리 실패(다음 주기에 다시 봅니다)", e);
        }
    }
}
