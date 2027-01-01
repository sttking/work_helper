package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 호출자가 정한 workflowId 로 여는 새 turn 은 행을 새로 넣기만 한다. 같은 ID 의 행이 이미 있으면
 *          (재사용 검사 뒤에 동시에 들어온 같은 ID 가 먼저 커밋한 경우 포함) 거부되고, 그 turn 의 종단 상태·종료 시각·질문은
 *          그대로 남는다 — resume 으로 덮지 않는다.
 *
 * Rule: CV-C10
 */
class DirectTurnNeverTakesOverAnExistingRowTest extends BaseIntegrationTest {

    @Autowired private WorkflowService workflowService;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private TextStoreService textStoreService;
    @PersistenceContext private EntityManager entityManager;

    private static final String OWNER = "direct-turn-" + UUID.randomUUID();

    @Test
    void anExistingRowIsRejected_andItsTurnStaysAsItWas() {
        String workflowId = "wf-" + UUID.randomUUID();
        workflowService.createWorkflow(workflowId, OWNER, "첫 질문", WorkflowType.NL2SQL);
        workflowService.completeWorkflow(workflowId);
        entityManager.flush();
        entityManager.clear();

        assertThatThrownBy(() -> workflowService.createWorkflow(workflowId, OWNER, "둘째 질문", WorkflowType.NL2SQL))
                .isInstanceOf(DataIntegrityViolationException.class);

        entityManager.clear();
        Workflow kept = workflowRepository.findByWorkflowId(workflowId).orElseThrow();
        assertThat(kept.getWorkflowStatus()).isEqualTo(WorkflowStatus.completed);
        assertThat(kept.getWorkflowEnd()).isNotNull();
        assertThat(textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId, WorkflowService.INPUT_QUESTION_FIELD))
                .isEqualTo("첫 질문");
    }

    @Test
    void aFreshIdOpensAnActiveTurnWithItsQuestion() {
        String workflowId = "wf-" + UUID.randomUUID();

        workflowService.createWorkflow(workflowId, OWNER, "이번 달 매출", WorkflowType.NL2SQL);

        entityManager.clear();
        Workflow opened = workflowRepository.findByWorkflowId(workflowId).orElseThrow();
        assertThat(opened.getWorkflowStatus()).isEqualTo(WorkflowStatus.active);
        assertThat(opened.getUserId()).isEqualTo(OWNER);
        assertThat(textStoreService.read(TextStoreEntityType.WORKFLOW, workflowId, WorkflowService.INPUT_QUESTION_FIELD))
                .isEqualTo("이번 달 매출");
    }
}
