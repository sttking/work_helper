package com.daquv.quviagent.session;

import org.springframework.stereotype.Component;

import com.daquv.quviagent.account.Accounts;
import com.daquv.quviagent.settings.ChatSurface;
import com.daquv.quviagent.settings.ChatSurfaceFloors;
import com.daquv.quviagent.store.SessionStore;

/**
 * 답의 SQL 이 이 사람에게 서는가 — 그 대화가 선 Universe 의 SQL 편집기({@code sqlEditor}) 하한선을 넘는가. 운영자가 고르지 않은
 * Universe 는 기본 하한선(Universe Admin)이다.
 *
 * <p>계약: 쓸 수 없는 계정·quring 에 없는 사람은 서지 않는다 — 모르는 사람을 모두로 읽으면 SQL 자리가 조용히 열린다.
 */
@Component
class SqlFloor {

    private final Accounts accounts;
    private final ChatSurfaceFloors floors;
    private final SessionStore store;

    SqlFloor(Accounts accounts, ChatSurfaceFloors floors, SessionStore store) {
        this.accounts = accounts;
        this.floors = floors;
        this.store = store;
    }

    boolean admits(String person, String sessionId) {
        // 어느 Universe 도 적히지 않은 대화는 Universe 없이 선 대화다.
        long universe = store.universe(sessionId).orElse(ChatSurfaceFloors.NO_UNIVERSE);
        return accounts.usable(person).map(a -> floors.admits(a, universe, ChatSurface.SQL_EDITOR)).orElse(false);
    }
}
