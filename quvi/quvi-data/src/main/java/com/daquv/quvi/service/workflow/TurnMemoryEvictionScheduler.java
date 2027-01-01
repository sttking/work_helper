package com.daquv.quvi.service.workflow;

import com.daquv.quvi.agent.common.AgentCancellationRegistry;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 이 process 메모리에 남은 잊힌 취소 플래그를 걷는다. DB 의 행은 건드리지 않는다 — 그것은
 * {@link WorkflowPurgeScheduler} 의 일이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class TurnMemoryEvictionScheduler {

    private final AgentCancellationRegistry cancellationRegistry;

    @Scheduled(fixedRateString = "${app.workflow.cleanup-interval-ms:300000}")
    public void evictForgottenCancellations() {
        try {
            // 취소 플래그는 종단에서 remove 되지만, 종단이 영영 안 오는 키(이미 죽은 고아 turn 을
            // 취소한 경우)가 남는다. 프로세스 수명 동안 단조 증가하므로 여기서 나이로 걷는다.
            int flags = cancellationRegistry.evictOlderThan(
                    AgentCancellationRegistry.FORGOTTEN_KEY_MAX_AGE_MS);
            if (flags > 0) {
                log.info("정리 완료 - 잊힌 취소 플래그: {}건 (잔여 {}건)", flags, cancellationRegistry.size());
            }
        } catch (Exception e) {
            log.error("클린업 스케줄러 오류", e);
        }
    }
}
