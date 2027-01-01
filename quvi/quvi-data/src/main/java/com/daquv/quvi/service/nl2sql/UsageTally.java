package com.daquv.quvi.service.nl2sql;

import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.Set;

import com.daquv.quvi.entity.Workflow;

/** 분석 근거 집계에서 한 Semantic Layer 항목을 SQL 이 쓴 turn 수·계정 수·마지막 사용. 건수는 turn 단위다. */
final class UsageTally {

    private int turns;
    private final Set<String> accounts = new HashSet<>();
    private LocalDateTime lastUsed;
    private Workflow countedTurn;

    /**
     * 한 turn 은 한 {@link Workflow} 다 — 방금 센 turn 으로 다시 부르면 세지 않는다. 그래서 한 turn 의 호출은 이어서
     * 해야 한다(다른 turn 을 사이에 끼우면 같은 turn 이 두 번 센다).
     */
    void use(Workflow turn) {
        if (turn == countedTurn) {
            return;
        }
        countedTurn = turn;
        turns++;
        if (turn.getUserId() != null) {
            accounts.add(turn.getUserId());
        }
        if (lastUsed == null || (turn.getWorkflowStart() != null && turn.getWorkflowStart().isAfter(lastUsed))) {
            lastUsed = turn.getWorkflowStart();
        }
    }

    int turns() {
        return turns;
    }

    int accounts() {
        return accounts.size();
    }

    LocalDateTime lastUsed() {
        return lastUsed;
    }
}
