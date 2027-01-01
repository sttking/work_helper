package com.daquv.quviagent.session;

import java.time.Duration;

import org.springframework.scheduling.annotation.Scheduled;

/** 말 없이 멈춘 턴을 찾는 주기 — 턴은 연 인스턴스만 멈출 수 있어 모든 인스턴스가 자기 것에 대해 돈다. */
final class SilenceWatch {

    private final SessionService sessions;
    private final Duration timeout;

    SilenceWatch(SessionService sessions, Duration timeout) {
        this.sessions = sessions;
        this.timeout = timeout;
    }

    @Scheduled(initialDelayString = "${quvi.agent.orchestrator.silence-check-ms:15000}",
            fixedDelayString = "${quvi.agent.orchestrator.silence-check-ms:15000}")
    void scheduled() {
        sessions.stopSilentTurns(timeout);
    }
}
