package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 답으로 고치는 run 의 Issue·Branch 와 Branch 에 쓴 표시가 text_store 칸에서 turn 행의 컬럼으로 옮겨질 때,
 * 배포에 남아 있던 값은 기동 한 번으로 그 turn 의 행에 같은 값으로 서고(고른 Branch 가 없거나 아직 쓰지 않은 run 은 비어 있는
 * 그대로), 새 코드가 먼저 적은 값은 덮이지 않으며, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class WorkflowAnswerColumnsMigrationTest extends BaseIntegrationTest {

    @Autowired private WorkflowAnswerColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(WorkflowAnswerColumnsMigration.MARKER_ID);
    }

    @Test
    void storedValuesLandOnTheirOwnTurnsRow() {
        String wrote = newWorkflow("wf-answer-mig-1");
        String noBranch = newWorkflow("wf-answer-mig-2");
        old(wrote, WorkflowAnswerColumnsMigration.ISSUE_FIELD, "9");
        old(wrote, WorkflowAnswerColumnsMigration.BRANCH_FIELD, "77");
        old(wrote, WorkflowAnswerColumnsMigration.WROTE_FIELD, "true");
        old(noBranch, WorkflowAnswerColumnsMigration.ISSUE_FIELD, "10");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        Workflow w = row(wrote);
        assertThat(w.getAnswerIssueId()).isEqualTo(9L);
        assertThat(w.getAnswerBranchVersionId()).isEqualTo(77L);
        assertThat(w.isAnswerWroteToBranch()).isTrue();
        Workflow n = row(noBranch);
        assertThat(n.getAnswerIssueId()).isEqualTo(10L);
        assertThat(n.getAnswerBranchVersionId()).isNull();
        assertThat(n.isAnswerWroteToBranch()).isFalse();
        assertThat(startupCorrections.existsById(WorkflowAnswerColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aValueTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        String written = newWorkflow("wf-answer-mig-3");
        String late = newWorkflow("wf-answer-mig-4");
        workflowRepository.recordAnswer(written, 9L, 77L);
        old(written, WorkflowAnswerColumnsMigration.ISSUE_FIELD, "5");
        old(written, WorkflowAnswerColumnsMigration.BRANCH_FIELD, "55");

        migration.run(null);
        old(late, WorkflowAnswerColumnsMigration.ISSUE_FIELD, "6");
        old(late, WorkflowAnswerColumnsMigration.WROTE_FIELD, "true");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(written).getAnswerIssueId()).isEqualTo(9L);
        assertThat(row(written).getAnswerBranchVersionId()).isEqualTo(77L);
        assertThat(row(late).getAnswerIssueId()).isNull();
        assertThat(row(late).isAnswerWroteToBranch()).isFalse();
    }

    private Workflow row(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId).orElseThrow();
    }

    private String newWorkflow(String workflowId) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId)
                .workflowType(WorkflowType.SURVEY_ANSWER).workflowStatus(WorkflowStatus.active)
                .workflowStart(LocalDateTime.now()).build());
        return workflowId;
    }

    private void old(String workflowId, String field, String value) {
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, field, value);
    }
}
