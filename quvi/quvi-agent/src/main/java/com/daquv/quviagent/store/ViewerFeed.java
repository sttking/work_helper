package com.daquv.quviagent.store;

import java.util.List;
import java.util.function.Consumer;

/**
 * 한 구독자(사람)가 보는 스트림 — 그 사람에게 보이지 않는 이벤트를 거르고, 남은 이벤트에 <b>그 사람이 본 이벤트의 순번</b>으로
 * 번호를 다시 매긴다. 대화의 이벤트 번호는 모든 참가자가 한 수열이라 그대로 내보내면 숨긴 이벤트가 번호의 빈틈으로 드러난다.
 *
 * <p>불변식: 락({@link SessionFeed#lock()}) 안에서만 불린다. 저장된 이벤트가 보이면 순번이 하나 오르고 라이브 전용 이벤트는
 * 그 순번 아래 칸을 센다. 보이는 이벤트의 집합은 늘기만 하고(공유도 새 이벤트다) 순번은 뒤로 밀리지 않는다.
 */
final class ViewerFeed implements Consumer<FeedEvent> {

    private final String person;
    private final Consumer<FeedEvent> sink;
    private long rank;
    private long sub;
    // 이 사람에게 마지막으로 알린 대화 상태 — 같은 상태를 되풀이해 알리지 않는다(숨은 이벤트가 쌓였다는 것도 새지 않는다).
    private String lastState;

    ViewerFeed(String person, long rank, Consumer<FeedEvent> sink) {
        this.person = person;
        this.rank = rank;
        this.sink = sink;
    }

    String person() {
        return person;
    }

    /** 이 사람이 마지막으로 본 저장 이벤트의 순번. */
    long rank() {
        return rank;
    }

    /** 이 사람의 다음 라이브 전용 번호. 칸이 다 찼으면 -1 이다(완료된 모양이 곧 온다). */
    long nextLive() {
        if (sub >= SessionFeed.SUB_MASK) {
            return -1;
        }
        sub++;
        return (rank << SessionFeed.SUB_BITS) | sub;
    }

    /**
     * 락 안에서. 사건 기록에서 따라잡은 이벤트를 낸다 — 이 사람에게 보이는 것만 이미 순번 번호가 붙어 있다.
     *
     * @param rankAfter 따라잡은 뒤 이 사람이 본 저장 이벤트의 순번. 보이지 않는 이벤트만 쌓였으면 그대로다
     */
    void serve(List<FeedEvent> events, long rankAfter) {
        for (FeedEvent e : events) {
            sink.accept(e);
        }
        if (rankAfter != rank) {
            rank = rankAfter;
            sub = 0;
        }
    }

    /** 락 안에서. 상태가 마지막으로 알린 것과 다르면 알린다. */
    void serveState(String state, String owner) {
        String shown = stateFor(state, owner);
        if (shown == null || shown.equals(lastState)) {
            return;
        }
        long seq = nextLive();
        if (seq >= 0) {
            lastState = shown;
            sink.accept(new FeedEvent(seq, null, shown));
        }
    }

    /** 붙을 때 알린 상태를 적는다. */
    void noteState(String state) {
        lastState = state;
    }

    /** 락 안에서. 전체 이벤트 하나를 이 사람의 것으로 옮겨 구독자에게 낸다. 보이지 않으면 아무것도 내지 않는다. */
    @Override
    public void accept(FeedEvent global) {
        if (global.event() != null && !global.visibleTo(person)) {
            return;
        }
        if (global.event() != null && (global.seq() & SessionFeed.SUB_MASK) == 0) {
            rank++;
            sub = 0;
            sink.accept(new FeedEvent(rank << SessionFeed.SUB_BITS, global.event(), null, global.workflowStatus(),
                    global.owner(), global.retracted(), global.at()));
            return;
        }
        long seq = nextLive();
        if (seq < 0) {
            return;
        }
        String state = stateFor(global);
        if (state != null) {
            lastState = state;
        }
        sink.accept(new FeedEvent(seq, global.event(), state, global.workflowStatus(), global.owner(),
                global.retracted(), global.at()));
    }

    /** 요청자가 아닌 사람에게 질문 대기는 그냥 실행 중이다 — 무엇을 묻는지는 물론 묻고 있다는 것도 말하지 않는다. */
    String stateFor(FeedEvent global) {
        return stateFor(global.state(), global.owner());
    }

    String stateFor(String state, String owner) {
        if (state == null) {
            return null;
        }
        return "asking".equals(state) && owner != null && !owner.equals(person) ? "running" : state;
    }
}
