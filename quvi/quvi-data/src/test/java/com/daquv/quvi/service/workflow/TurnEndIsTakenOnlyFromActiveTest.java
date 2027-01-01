package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.WorkflowRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — cancel-and-replace 와 turn 의 실행 종단(완료·오류·대기)은 active 인 turn 만 옮긴다. 교체를 읽은 뒤에
 *          끝난 turn 은 끝난 그대로 남고, 교체된 turn 은 끝까지 돌아도 CANCELED 로 남는다 — 한 turn 이 두 번 끝나지 않는다.
 *
 * Rule: CV-C7
 */
class TurnEndIsTakenOnlyFromActiveTest extends BaseIntegrationTest {

    @Autowired private WorkflowService workflowService;
    @Autowired private WorkflowRepository workflowRepository;
    @PersistenceContext private EntityManager entityManager;

    private static final String OWNER = "turn-end-" + UUID.randomUUID();

    @Test
    void aTurnThatEndedBeforeTheReplacementLandsKeepsItsEnd() {
        String workflowId = openTurn();
        assertThat(workflowService.completeIfActive(workflowId)).isTrue();

        assertThat(workflowService.cancelForReplacement(workflowId)).isFalse();

        assertThat(statusOf(workflowId)).isEqualTo(WorkflowStatus.completed);
    }

    @Test
    void aReplacedTurnThatRunsToTheEndStaysCanceled() {
        String workflowId = openTurn();
        assertThat(workflowService.cancelForReplacement(workflowId)).isTrue();

        assertThat(workflowService.completeIfActive(workflowId)).isFalse();
        assertThat(workflowService.markErrorIfActive(workflowId)).isFalse();
        assertThat(workflowService.waitingIfActive(workflowId)).isFalse();

        Workflow kept = rowOf(workflowId);
        assertThat(kept.getWorkflowStatus()).isEqualTo(WorkflowStatus.canceled);
        assertThat(kept.getWorkflowEnd()).isNotNull();
    }

    @Test
    void anActiveTurnStillEndsEachWay() {
        String completed = openTurn();
        String failed = openTurn();
        String askingBack = openTurn();

        assertThat(workflowService.completeIfActive(completed)).isTrue();
        assertThat(workflowService.markErrorIfActive(failed)).isTrue();
        assertThat(workflowService.waitingIfActive(askingBack)).isTrue();

        assertThat(statusOf(completed)).isEqualTo(WorkflowStatus.completed);
        assertThat(statusOf(failed)).isEqualTo(WorkflowStatus.error);
        Workflow waiting = rowOf(askingBack);
        assertThat(waiting.getWorkflowStatus()).isEqualTo(WorkflowStatus.waiting);
        assertThat(waiting.getWorkflowEnd()).isNull();
    }

    private String openTurn() {
        String workflowId = "wf-" + UUID.randomUUID();
        workflowService.createWorkflow(workflowId, OWNER, "이번 달 매출", WorkflowType.NL2SQL);
        return workflowId;
    }

    private WorkflowStatus statusOf(String workflowId) {
        return rowOf(workflowId).getWorkflowStatus();
    }

    private Workflow rowOf(String workflowId) {
        entityManager.clear();
        return workflowRepository.findByWorkflowId(workflowId).orElseThrow();
    }
}
