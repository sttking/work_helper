package com.daquv.quvi.service.document;

import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.daquv.quvi.service.scheduler.OwnThreadTick;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * Document Index 의 <b>주기 발화</b>. 기본 1시간 간격, {@code quvi.document.index.interval-ms} 로 조정.
 *
 * <p>한 바퀴는 {@link DocumentRefreshRunner} 가 소유한다 — 저장 직후·사람이 누르는 즉시 실행이 같은 경로를 타야 해서 여기에 두지
 * 않았다. 여기가 정하는 것은 <b>언제</b>뿐이다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class DocumentIndexScheduler {

    private final DocumentRefreshRunner runner;
    private final OwnThreadTick thread = new OwnThreadTick("document-index");

    @Scheduled(fixedRateString = "${quvi.document.index.interval-ms:3600000}",
            initialDelayString = "${quvi.document.index.initial-delay-ms:600000}")
    public void refresh() {
        thread.submit(() -> {
            if (runner.runAll().isEmpty()) {
                log.debug("[document-index] 다른 주체가 정합 진행 중 — 이번 tick skip");
            }
        });
    }

    @PreDestroy
    void shutdown() {
        thread.close();
    }
}
