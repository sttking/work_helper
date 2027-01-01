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
import com.daquv.quvi.service.analysisintent.AnalysisIntentDecision;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — turn 이 받은 분석 의도 판정이 text_store 칸에서 turn 행의 컬럼으로 옮겨질 때, 배포에 남아 있던 판정은 기동
 * 한 번으로 그 turn 의 행에 같은 값으로 서고(선택지의 뜻이 아닌 값은 서지 않는다), 새 코드가 먼저 적은 판정은 덮이지 않으며, 끝
 * 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class WorkflowAnalysisIntentColumnMigrationTest extends BaseIntegrationTest {

    @Autowired private WorkflowAnalysisIntentColumnMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(WorkflowAnalysisIntentColumnMigration.MARKER_ID);
    }

    @Test
    void storedVerdictsLandOnTheirOwnTurnsRow() {
        String retired = newWorkflow("wf-intent-mig-1");
        String plain = newWorkflow("wf-intent-mig-2");
        String unreadable = newWorkflow("wf-intent-mig-3");
        old(retired, "cause");
        old(plain, " " + AnalysisIntentDecision.NOT_ANALYSIS + "\n");
        old(unreadable, "causal");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        // 둘로 줄기 전에 저장된 값은 analysis 로 읽는다
        assertThat(row(retired).getAnalysisIntent()).isEqualTo(AnalysisIntentDecision.ANALYSIS);
        assertThat(row(plain).getAnalysisIntent()).isEqualTo(AnalysisIntentDecision.NOT_ANALYSIS);
        assertThat(row(unreadable).getAnalysisIntent()).isNull();
        assertThat(startupCorrections.existsById(WorkflowAnalysisIntentColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aVerdictTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        String written = newWorkflow("wf-intent-mig-4");
        String late = newWorkflow("wf-intent-mig-5");
        workflowRepository.updateAnalysisIntent(written, AnalysisIntentDecision.NOT_ANALYSIS);
        old(written, AnalysisIntentDecision.ANALYSIS);

        migration.run(null);
        old(late, AnalysisIntentDecision.ANALYSIS);
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(written).getAnalysisIntent()).isEqualTo(AnalysisIntentDecision.NOT_ANALYSIS);
        assertThat(row(late).getAnalysisIntent()).isNull();
    }

    private Workflow row(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId).orElseThrow();
    }

    private String newWorkflow(String workflowId) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId)
                .workflowType(WorkflowType.NL2SQL).workflowStatus(WorkflowStatus.completed)
                .workflowStart(LocalDateTime.now()).build());
        return workflowId;
    }

    private void old(String workflowId, String value) {
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, WorkflowAnalysisIntentColumnMigration.VERDICT_FIELD,
                value);
    }
}
