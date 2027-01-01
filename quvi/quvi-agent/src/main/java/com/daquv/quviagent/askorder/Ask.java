package com.daquv.quviagent.askorder;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Ask 하나의 지금 모습. 시각은 UTC 벽시계다.
 *
 * @param step       마지막으로 물은 단계. 아직 아무에게도 묻지 않았으면 0
 * @param asked      물은 사람 모두, 물은 순서대로
 * @param answer     답이 오지 않았으면 null
 * @param answeredBy 답했거나, 어떻게 되었는지 모르는 결정을 누른 사람. 없으면 null
 * @param nextAt     다음 단계로 넘어갈 때. 더 넘어갈 것이 없으면 null
 * @param closedAt   끝난 때. 열려 있으면 null
 */
public record Ask(long id, long orderId, String sessionId, String asker, State state, int step, List<Asked> asked,
                  String body, String answer, String answeredBy, LocalDateTime createdAt, LocalDateTime nextAt,
                  Long universeId, LocalDateTime closedAt) {

    public enum State {
        OPEN,
        /** 모두에게 물었고 시간이 지났다 — 답은 아직 받는다. */
        UNANSWERED,
        /** 한 사람이 누른 결정을 서버에 보내는 중이다 — 끝나거나 다시 열린다. */
        DECIDING,
        ANSWERED,
        /** 한 사람이 누른 결정을 서버에 보냈지만 어떻게 되었는지 모른다 — 다시 보내지 않고 끝났다. */
        UNSURE,
        WITHDRAWN,
        /** 물을 수 있는 사람이 하나도 없어 끝났다. */
        NOBODY;

        /** 더는 답을 받지 않는다. */
        public boolean ended() {
            return this != OPEN && this != UNANSWERED && this != DECIDING;
        }

        static State of(QuringAsk ask) {
            return switch (ask.getStatus()) {
                case QuringAsk.OPEN -> ask.getUnansweredAt() == null ? OPEN : UNANSWERED;
                case QuringAsk.DECIDING -> DECIDING;
                case QuringAsk.ANSWERED -> ANSWERED;
                case QuringAsk.UNSURE -> UNSURE;
                case QuringAsk.NOBODY -> NOBODY;
                default -> WITHDRAWN;
            };
        }
    }

    /**
     * @param passed      자기가 정할 일이 아니라고 했다
     * @param cardSession 이 사람에게 카드를 세우려고 연 대화. 아직 세우지 못했으면 null
     */
    public record Asked(String person, int step, LocalDateTime at, boolean passed, String cardSession) {
    }

    /**
     * 한 사람 앞에 선 카드.
     *
     * @param sessionId 그 사람에게 연 대화
     * @param at        카드가 선 때
     */
    public record Card(Ask ask, String person, String sessionId, LocalDateTime at) {
    }

    /** 카드를 세워야 하는데 아직 서지 않은 사람. */
    public record Uncarded(Ask ask, String person) {
    }
}
