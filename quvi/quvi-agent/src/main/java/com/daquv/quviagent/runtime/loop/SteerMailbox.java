package com.daquv.quviagent.runtime.loop;

import java.util.ArrayList;
import java.util.List;

/**
 * 돌고 있는 workflow 에 사람이 보탠 말의 우편함. 쌓는 쪽은 요청 스레드, 꺼내는 쪽은 agent loop 스레드다.
 *
 * <p>계약: {@link #close} 뒤에는 {@link #offer} 가 거절한다 — 호출자는 그 말을 새 workflow 으로 보내야 한다. 닫는 순간 꺼내지
 * 못한 말은 {@link #close} 가 돌려주므로 쌓이고도 아무도 못 본 말은 없다.
 */
public final class SteerMailbox implements UserInbox {

    private final List<Word> waiting = new ArrayList<>();
    private final List<String> taken = new ArrayList<>();
    private boolean open = true;

    public synchronized boolean offer(Word word) {
        if (!open) {
            return false;
        }
        waiting.add(word);
        return true;
    }

    public synchronized List<Word> waiting() {
        return List.copyOf(waiting);
    }

    private static List<String> texts(List<Word> words) {
        return words.stream().map(Word::text).toList();
    }

    /** 아직 꺼내지 않은 말 하나를 거둔다 — 같은 말이 여럿이면 마지막 것. 꺼냈거나 없으면 false. */
    public synchronized boolean withdraw(String text) {
        int at = texts(waiting).lastIndexOf(text);
        if (at < 0) {
            return false;
        }
        waiting.remove(at);
        return true;
    }

    @Override
    public synchronized List<Word> drain() {
        List<Word> out = List.copyOf(waiting);
        waiting.clear();
        taken.addAll(texts(out));
        return out;
    }

    /**
     * 가져갈 수 있는 구간이 끝났다 — 이후 {@link #offer} 는 거절한다. 쌓인 말은 그대로 둬서 {@link #close} 가 돌려준다.
     * 조회 loop 가 끝난 뒤의 답 작성 단계는 말을 가져가지 못하는데, 그 구간 내내 받아 두면 화면이 대기로만 보이다 workflow 이 끝난
     * 뒤에야 새 workflow 으로 보낸다.
     */
    public synchronized void endAccepting() {
        open = false;
    }

    /** workflow 이 끝났다 — 이후 {@link #offer} 는 거절한다. 받히지 못한 말과 받힌 말을 함께 돌려준다. */
    public synchronized Outcome close() {
        open = false;
        Outcome outcome = new Outcome(List.copyOf(taken), List.copyOf(waiting),
                waiting.isEmpty() ? "" : waiting.get(waiting.size() - 1).screen());
        waiting.clear();
        return outcome;
    }

    /**
     * @param taken   이 workflow 가 받은 말
     * @param untaken 받지 못한 말 — 호출자가 새 workflow 으로 보낸다
     * @param screen  받지 못한 마지막 말의 화면
     */
    public record Outcome(List<String> taken, List<Word> untaken, String screen) {
        public boolean isEmpty() {
            return taken.isEmpty() && untaken.isEmpty();
        }
    }
}
