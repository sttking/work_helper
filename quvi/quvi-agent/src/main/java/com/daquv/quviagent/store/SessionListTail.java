package com.daquv.quviagent.store;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import lombok.extern.slf4j.Slf4j;

/**
 * 다른 인스턴스에서 바뀐 대화 목록 줄을 이 인스턴스에 열린 목록 스트림에 흘린다 — 프로세스 하나가 정해진 간격으로 스트림이 열린 사람
 * 모두의 바뀐 줄을 한꺼번에 읽는다(연결마다가 아니다). 대화 스트림의 따라잡기와 같은 방식이다.
 */
@Slf4j
final class SessionListTail {

    private final SessionListFeed feed;
    private final long intervalMs;
    private ScheduledExecutorService scheduler;

    /** @param intervalMs 읽는 간격. 0 이하면 스스로 돌지 않는다({@link #pollOnce} 만 있다) */
    SessionListTail(SessionListFeed feed, long intervalMs) {
        this.feed = feed;
        this.intervalMs = intervalMs;
    }

    void start() {
        if (intervalMs <= 0) {
            log.info("[session-list] 다른 인스턴스에서 바뀐 목록 줄을 따라잡는 주기 읽기가 꺼져 있다(quvi.agent.session.stream-poll-ms)");
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "session-list-tail");
            t.setDaemon(true);
            return t;
        });
        scheduler.scheduleWithFixedDelay(this::scheduled, intervalMs, intervalMs, TimeUnit.MILLISECONDS);
    }

    void stop() {
        if (scheduler != null) {
            scheduler.shutdownNow();
        }
    }

    private void scheduled() {
        try {
            pollOnce();
        } catch (RuntimeException e) {
            log.warn("[session-list] 바뀐 목록 줄을 읽지 못했다 — 다음 주기에 다시: {}", e.toString());
        }
    }

    /** @return 알린 줄의 수. 열린 목록 스트림이 없으면 질의하지 않는다 */
    int pollOnce() {
        return feed.pollOnce();
    }
}
