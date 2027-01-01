package com.daquv.quviagent.store;

import java.util.Optional;

/**
 * 대화 한 칸의 주인과 쓸 수 있는지를 읽는다 — 서비스 간 소유자 조회({@code GET /internal/sessions/{id}})만 쓴다. 대화 내용·참가자는
 * 돌려주지 않고 쓰지도 않는다.
 *
 * <p>계약: 주인은 대화를 만든 사람이고, 부른 사람은 지금 도는 턴을 일으킨 사람이다(참가자가 여럿이어도 한 턴의 사람은 하나 — 도는 턴을
 * 남이 일으켰으면 말은 합류하지 못하고 거절된다). 지워진 줄도 돌려준다 — 없는 대화와 지운 대화를 가르는 것은 부르는 쪽이다.
 */
public interface SessionOwners {

    /** @return 그런 대화가 없으면 비어 있다(보관 기간이 지나 줄째 지워진 것 포함) */
    Optional<Standing> of(String sessionId);

    /**
     * @param ownerId 대화를 만든 사람의 키. 만든 사람이 기록되지 않은 대화면 null
     * @param askerId 지금 도는 턴을 일으킨 사람의 키 — 턴이 사람 없이 돌면(트리거) 주인의 키. 도는 턴이 없으면 null
     * @param state   {@link State}
     */
    record Standing(String ownerId, String askerId, State state) {
    }

    enum State {
        /** 지금도 턴을 돌 수 있다. */
        ACTIVE,
        /** 끝난 대화 — 더는 돌 수 없다. */
        ENDED,
        /** 사람이 지웠거나 참가자가 모두 나가 숨겨졌다. */
        DELETED
    }
}
