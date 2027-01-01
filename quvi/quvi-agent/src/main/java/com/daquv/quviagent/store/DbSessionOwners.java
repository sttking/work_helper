package com.daquv.quviagent.store;

import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.PageRequest;

final class DbSessionOwners implements SessionOwners {

    private final QuringSessionRepository sessions;
    private final QuringWorkflowRepository workflows;

    DbSessionOwners(QuringSessionRepository sessions, QuringWorkflowRepository workflows) {
        this.sessions = sessions;
        this.workflows = workflows;
    }

    @Override
    public Optional<Standing> of(String sessionId) {
        return sessions.findById(sessionId).map(s -> new Standing(s.getUserId(), askerOf(s), stateOf(s)));
    }

    // 한 대화에서 도는 턴은 하나이고 한 사람이 일으킨다 — 남이 일으킨 턴이 도는 동안의 말은 합류하지 못하고 거절된다.
    private String askerOf(QuringSession s) {
        List<QuringWorkflow> latest = workflows.latestRuns(s.getSessionId(), PageRequest.of(0, 1));
        if (latest.isEmpty() || !DbSessionStore.STATUS_RUNNING.equals(latest.get(0).getWorkflowStatus())) {
            return null;
        }
        String person = latest.get(0).getUserId();
        return person != null ? person : s.getUserId();
    }

    private static State stateOf(QuringSession s) {
        if (s.getDeletedAt() != null) {
            return State.DELETED;
        }
        return s.getSessionEnd() != null || !DbSessionStore.SESSION_ACTIVE.equals(s.getSessionStatus())
                ? State.ENDED : State.ACTIVE;
    }
}
