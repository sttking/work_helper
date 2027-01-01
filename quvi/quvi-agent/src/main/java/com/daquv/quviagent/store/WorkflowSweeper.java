package com.daquv.quviagent.store;

import com.daquv.quviagent.coordination.AgentInstance;
import com.daquv.quviagent.coordination.Sweeper;

/**
 * 끊긴 턴의 기록 — 도는 중인데 소유자 쌍의 heartbeat 가 만료한 턴을 {@code interrupted}(끊긴 이유 {@code owner_lost})로 바꾼다.
 * 이름을 운영자가 정해 준 배포는 뜨자마자 같은 이름의 이전 boot 가 돌리던 턴을 {@code restarted} 로 끝낸다.
 */
final class WorkflowSweeper implements Sweeper {

    private final DbSessionStore store;

    WorkflowSweeper(DbSessionStore store) {
        this.store = store;
    }

    @Override
    public String name() {
        return "workflow";
    }

    @Override
    public int order() {
        return 10;
    }

    @Override
    public int sweep() {
        return store.interruptOrphaned();
    }

    @Override
    public int startup(AgentInstance self) {
        return store.interruptEarlierBoots(self);
    }
}
