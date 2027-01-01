package com.daquv.quviagent.trigger;

import com.daquv.quviagent.account.Account;
import com.daquv.quviagent.account.Role;
import com.daquv.quviagent.store.FinishedTurns.PersonTurn;

/**
 * 한 사람이 남의 끝난 턴을 읽을 수 있는가 — 그 턴의 사람이거나, System Admin 이거나, 그 턴의 Universe 에 닿는 Universe Admin 이다
 * (web_quvi 에서 Universe Admin 이 자기 Universe 의 모든 턴의 Trace 를 읽는 것과 같다). 트리거가 발화할 때마다, 도구가 부를 때마다 그
 * 순간의 계정으로 다시 잰다. 사람의 방에서 부른 턴은 그 턴의 사람만 읽는다 — 관리자라고 남의 방을 읽지 않는다.
 */
final class TurnAccess {

    private TurnAccess() {
    }

    /** @param reader 쓸 수 있는 계정의 지금 모양 — 쓸 수 없는 계정이면 null 을 넘긴다(아무것도 읽지 못한다) */
    static boolean mayRead(Account reader, PersonTurn turn) {
        if (reader == null || turn == null) {
            return false;
        }
        if (reader.userId().equals(turn.userId())) {
            return true;
        }
        if (turn.room()) {
            return false;
        }
        return reader.roles().contains(Role.SYSTEM_ADMIN)
                || reader.roles().contains(Role.UNIVERSE_ADMIN) && reader.reaches(turn.universeId());
    }
}
