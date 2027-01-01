package com.daquv.quvi.service.sl.drift;

import lombok.RequiredArgsConstructor;
import com.daquv.quvi.service.scheduler.OwnThreadTick;
import jakarta.annotation.PreDestroy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Drift Watch 의 tick. 켠 Universe 가 없으면 lease 를 잡고 놓을 뿐이다. */
@Component
@RequiredArgsConstructor
public class DriftWatchScheduler {

    private final DriftWatchRunner runner;
    private final OwnThreadTick thread = new OwnThreadTick("drift-watch");

    @Scheduled(fixedDelayString = "${quvi.sl.drift-watch.tick-ms:3600000}",
            initialDelayString = "${quvi.sl.drift-watch.initial-delay-ms:900000}")
    public void tick() {
        thread.submit(runner::runDue);
    }

    @PreDestroy
    void shutdown() {
        thread.close();
    }
}
