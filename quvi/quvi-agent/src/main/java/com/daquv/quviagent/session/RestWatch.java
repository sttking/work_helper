package com.daquv.quviagent.session;

import java.time.Duration;

import org.springframework.scheduling.annotation.Scheduled;

/** 쉬는 세션을 찾는 주기 — 세션은 연 인스턴스만 놓을 수 있어 모든 인스턴스가 자기 것에 대해 돈다. */
final class RestWatch {

    private final SessionService sessions;
    private final Duration rest;
    private volatile Thread working;

    RestWatch(SessionService sessions, Duration rest) {
        this.sessions = sessions;
        this.rest = rest;
    }

    // 놓는 일은 샌드박스의 docker 를 부른다 — 주기 일들이 나눠 쓰는 스레드를 그동안 쥐지 않는다.
    @Scheduled(initialDelayString = "${quvi.agent.orchestrator.rest-check-ms:60000}",
            fixedDelayString = "${quvi.agent.orchestrator.rest-check-ms:60000}")
    void scheduled() {
        Thread before = working;
        if (before != null && before.isAlive()) {
            return;
        }
        Thread now = new Thread(() -> sessions.letGoRested(rest), "rested-sessions");
        now.setDaemon(true);
        now.start();
        working = now;
    }
}
