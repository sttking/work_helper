package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.TurnRetractionService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 철회된 turn 의 표시가 text_store 칸에서 turn 행의 컬럼으로 옮겨질 때, 배포에 남아 있던 철회는 기동 한 번으로
 * 그 turn 의 행에 같은 시각으로 서고(질문만 남긴 철회는 그 표시와 함께, 철회되지 않은 turn 은 비어 있는 그대로), 새 코드가 먼저 적은
 * 철회 시각은 덮이지 않으며, 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class WorkflowRetractionColumnsMigrationTest extends BaseIntegrationTest {

    private static final LocalDateTime OLD_AT = LocalDateTime.of(2026, 11, 1, 9, 30, 15);
    private static final LocalDateTime NEW_AT = LocalDateTime.of(2026, 11, 20, 8, 0);

    @Autowired private WorkflowRetractionColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private TurnRetractionService turnRetractionService;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(WorkflowRetractionColumnsMigration.MARKER_ID);
    }

    @Test
    void storedRetractionsLandOnTheirOwnTurnsRow() {
        String whole = newWorkflow("wf-retract-mig-1");
        String questionKept = newWorkflow("wf-retract-mig-2");
        String plain = newWorkflow("wf-retract-mig-3");
        old(whole, OLD_AT.toString());
        old(questionKept, OLD_AT.toString());
        textStoreService.write(TextStoreEntityType.WORKFLOW, questionKept,
                WorkflowRetractionColumnsMigration.KEEPS_QUESTION_FIELD, OLD_AT.toString());

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        List<String> ids = List.of(whole, questionKept, plain);
        assertThat(turnRetractionService.retractedAmong(ids)).containsExactlyInAnyOrder(whole, questionKept);
        assertThat(turnRetractionService.questionKeptAmong(ids)).containsExactly(questionKept);
        assertThat(retractedAt(whole)).isEqualTo(OLD_AT);
        assertThat(retractedAt(plain)).isNull();
        assertThat(startupCorrections.existsById(WorkflowRetractionColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aRetractionTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        String written = newWorkflow("wf-retract-mig-4");
        String late = newWorkflow("wf-retract-mig-5");
        workflowRepository.markRetracted(List.of(written), NEW_AT);
        old(written, OLD_AT.toString());

        migration.run(null);
        old(late, OLD_AT.toString());
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(retractedAt(written)).isEqualTo(NEW_AT);
        assertThat(turnRetractionService.isRetracted(late)).isFalse();
    }

    private String newWorkflow(String workflowId) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId)
                .workflowStatus(WorkflowStatus.completed).workflowStart(LocalDateTime.now()).build());
        return workflowId;
    }

    private void old(String workflowId, String retractedAt) {
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId,
                WorkflowRetractionColumnsMigration.RETRACTED_AT_FIELD, retractedAt);
    }

    private LocalDateTime retractedAt(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId).map(Workflow::getRetractedAt).orElse(null);
    }
}
