package com.daquv.quviagent.store;

import com.daquv.quviagent.adapter.event.OrchestratorEvent;

/**
 * 스트림에 나가는 이벤트 하나. {@code seq} 는 대화 안에서 낸 순서대로 늘고 SSE id 가 된다 — 말·Node·Workflow의 시작과 끝은
 * {@code eventNo << }{@link SessionFeed#SUB_BITS} 이고 토큰 조각 같은 라이브 전용 이벤트는 그 사이의 작은 번호다.
 *
 * @param event 오케스트레이터 이벤트. {@code state} 가 있으면 null
 * @param state 대화 상태가 바뀌었다는 알림({@code idle | running | asking}). {@code event} 가 있으면 null
 * @param workflowStatus 말·Node 가 속한 턴이 이미 끝났다면 그 상태 — 사건 기록에서 다시 만든 이벤트만 싣는다. 라이브 이벤트는 null(도는 턴)
 * @param owner 이 이벤트를 볼 수 있는 단 한 사람 — 보이는 범위가 요청자만인 말·Node·Workflow의 이벤트면 그 턴을 일으킨 사람, 대화 전체에
 *              보이는 이벤트면 null
 * @param retracted 질문 고치기로 물러난 말이다 — 사건 기록에서 다시 만든 이벤트만 싣는다
 * @param at 말·Node 의 이벤트가 적힌 때(epoch millis) — 라이브 이벤트는 낸 때. 모르면 null
 */
public record FeedEvent(long seq, OrchestratorEvent event, String state, String workflowStatus, String owner,
                        boolean retracted, Long at) {

    public FeedEvent(long seq, OrchestratorEvent event, String state, String workflowStatus, String owner) {
        this(seq, event, state, workflowStatus, owner, false, null);
    }

    public FeedEvent(long seq, OrchestratorEvent event, String state, String workflowStatus) {
        this(seq, event, state, workflowStatus, null);
    }

    public FeedEvent(long seq, OrchestratorEvent event, String state) {
        this(seq, event, state, null, null);
    }

    /** {@code person} 이 볼 수 있는 이벤트인가. */
    public boolean visibleTo(String person) {
        return owner == null || owner.equals(person);
    }
}
