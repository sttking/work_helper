package com.daquv.quviagent.store;

import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

import lombok.extern.slf4j.Slf4j;

/**
 * 다른 인스턴스가 쓴 새 말·Node 를 이 인스턴스에 붙은 스트림에 흘린다 — 프로세스 하나가 정해진 간격으로 붙은 대화 모두의 사건 기록 끝을
 * 한꺼번에 읽는다(연결마다가 아니다).
 *
 * <p>계약: 읽는 것은 "이 대화에 새 이벤트가 있다"는 신호뿐이고 내용은 {@link DbSessionStore#catchUp} 가 사람마다 보이는 범위로
 * 거르며 사건 기록에서 읽는다 — 신호가 보이지 않는 말·Node 의 존재(개수·번호)를 스트림에 싣지 않는다. 신호를 놓쳐도(읽기 실패·늦은 주기)
 * 다음 읽기가 같은 곳에서 이어 따라잡는다.
 *
 * <p>왜 인스턴스 협조(신호 행)가 아닌가: 쓰는 쪽이 받는 인스턴스를 알아야 하고 이벤트마다 행을 써야 하며, 쓰지 않는 길(끊긴 턴을
 * 닫는 정리)의 변화는 신호를 보내지 못한다. 폴링은 쓰기 경로에 아무것도 더하지 않고 붙은 스트림이 없으면 질의가 0이다.
 */
@Slf4j
final class SessionTail {

    private final DbSessionStore store;
    private final long intervalMs;
    private ScheduledExecutorService scheduler;

    /** @param intervalMs 읽는 간격. 0 이하면 스스로 돌지 않는다({@link #pollOnce} 만 있다) */
    SessionTail(DbSessionStore store, long intervalMs) {
        this.store = store;
        this.intervalMs = intervalMs;
    }

    void start() {
        if (intervalMs <= 0) {
            log.info("[stream] 다른 인스턴스가 쓴 말·Node 를 따라잡는 주기 읽기가 꺼져 있다(quvi.agent.session.stream-poll-ms)");
            return;
        }
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "session-tail");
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
            log.warn("[stream] 사건 기록 끝을 읽지 못했다 — 다음 주기에 다시: {}", e.toString());
        }
    }

    /**
     * 붙은 스트림이 있는 대화의 로그 끝을 읽고 앞선 대화를 따라잡힌다. 붙은 스트림이 없으면 질의하지 않는다.
     *
     * @return 따라잡힌 대화의 수
     */
    int pollOnce() {
        List<String> watched = store.watchedSessions();
        if (watched.isEmpty()) {
            return 0;
        }
        int caughtUp = 0;
        for (Map.Entry<String, Long> head : store.eventHeads(watched).entrySet()) {
            try {
                if (store.catchUp(head.getKey(), head.getValue())) {
                    caughtUp++;
                }
            } catch (RuntimeException e) {
                // 한 대화의 읽기 실패가 다른 대화를 막지 않는다 — 그 대화는 다음 주기에 같은 곳에서 이어 읽는다.
                log.warn("[stream] 대화 {} 를 따라잡지 못했다 — 다음 주기에 다시: {}", head.getKey(), e.toString());
            }
        }
        return caughtUp;
    }
}
