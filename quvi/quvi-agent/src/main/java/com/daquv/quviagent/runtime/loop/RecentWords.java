package com.daquv.quviagent.runtime.loop;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quviagent.adapter.event.Entry;
import com.daquv.quviagent.adapter.event.OrchestratorEvent;

/**
 * 열린 대화에서 사람마다 최근에 한 말. 모델이 받는 대화에서 고르지 않는다 — 거기에는 압축 요약과 도구 작업 기록도 user 메시지로 서고,
 * 누가 한 말인지 남지 않는다.
 */
public final class RecentWords {

    // 앱이 지은 말은 샘플에서 빠지므로 샘플 수보다 넉넉히 둔다.
    private static final int KEPT = 32;

    private final Map<String, Deque<String>> said = new HashMap<>();

    /** @param person 그 턴을 일으킨 사람. 사람의 말이 선 이벤트가 아니면 아무것도 하지 않는다 */
    public synchronized void note(String person, OrchestratorEvent event) {
        if (!(event instanceof OrchestratorEvent.EntryCompleted done) || !(done.entry() instanceof Entry.UserMessage words)
                || words.text() == null || words.text().isBlank()) {
            return;
        }
        Deque<String> own = said.computeIfAbsent(person, p -> new ArrayDeque<>());
        own.addLast(words.text());
        if (own.size() > KEPT) {
            own.removeFirst();
        }
    }

    /** {@code person} 이 마지막으로 한 말. 없으면 null */
    public synchronized String lastOf(String person) {
        Deque<String> own = said.get(person);
        return own == null ? null : own.peekLast();
    }

    /** {@code person} 자신의 말에서 고른 말투 샘플. 없으면 빈 목록 */
    public synchronized List<String> styleSamplesOf(String person) {
        Deque<String> own = said.get(person);
        return own == null ? List.of() : FollowUpQuestions.extractStyleSamples(List.copyOf(own));
    }
}
