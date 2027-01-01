package com.daquv.quvi.service.savedsql;

import java.util.Objects;

import com.daquv.quvi.repository.WorkflowRepository;

/**
 * 저장물이 출처로 적는 turn. 화면이 보낸 workflowId 를 그대로 믿지 않는다 — 저장하는 사람 자신의, 그 사람 Universe 의 turn 일 때만
 * 출처로 받는다. 남의 turn 을 적게 두면 그 turn 에 신호가 쌓여 Suggestion 순서를 밀고 Prospector 의 읽기를 부르고 Trace 에 "고친 뒤
 * 저장" 표시가 붙는다(SG-I16 — 신호는 사람이 자기 일에서 한 것이다).
 */
final class TurnOrigin {

    private TurnOrigin() {
    }

    /** 받을 수 없으면 null — 저장은 출처 없이 선다. */
    static String ownOrNull(WorkflowRepository workflows, String workflowId, String userId, Long universeId) {
        if (workflowId == null || workflowId.isBlank()) {
            return null;
        }
        return workflows.findByWorkflowId(workflowId.trim())
                .filter(w -> Objects.equals(w.getUserId(), userId))
                .filter(w -> w.getUniverseId() == null || Objects.equals(w.getUniverseId(), universeId))
                .map(w -> workflowId.trim())
                .orElse(null);
    }
}
