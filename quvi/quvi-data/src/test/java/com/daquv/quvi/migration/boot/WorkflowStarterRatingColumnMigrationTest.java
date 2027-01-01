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
 * Purpose: invariant — turn 의 문장이 받은 질문 평가가 text_store 칸에서 turn 행의 컬럼으로 옮겨질 때, 배포에 남아 있던 평가는 기동
 * 한 번으로 그 turn 의 행에 같은 글로 서고(컬럼 폭을 byte 로 넘는 평가는 서지 않는다), 새 코드가 먼저 적은 평가는 덮이지 않으며, 끝
 * 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class WorkflowStarterRatingColumnMigrationTest extends BaseIntegrationTest {

    private static final String RATING = "{\"score\":4,\"readsAlone\":true,\"namesNoOne\":true,\"dates\":[],"
            + "\"promptVersion\":\"pv1\",\"model\":\"model-x\",\"method\":\"GENERATION\"}";
    private static final String OTHER = RATING.replace("\"score\":4", "\"score\":2");

    @Autowired private WorkflowStarterRatingColumnMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(WorkflowStarterRatingColumnMigration.MARKER_ID);
    }

    @Test
    void storedRatingsLandOnTheirOwnTurnsRow() {
        String rated = newWorkflow("wf-rating-mig-1");
        String tooLong = newWorkflow("wf-rating-mig-2");
        old(rated, RATING);
        // H2 는 글자 수로 잰다 — 글자 수로는 들지만 byte 로 넘치는 글
        old(tooLong, RATING.replace("\"dates\":[]", "\"dates\":[{\"phrase\":\"" + "가".repeat(1400) + "\"}]"));

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(rated).getStarterRating()).isEqualTo(RATING);
        assertThat(row(tooLong).getStarterRating()).isNull();
        assertThat(startupCorrections.existsById(WorkflowStarterRatingColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aRatingTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        String written = newWorkflow("wf-rating-mig-3");
        String late = newWorkflow("wf-rating-mig-4");
        workflowRepository.updateStarterRating(written, RATING);
        old(written, OTHER);

        migration.run(null);
        old(late, RATING);
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(row(written).getStarterRating()).isEqualTo(RATING);
        assertThat(row(late).getStarterRating()).isNull();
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
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId, WorkflowStarterRatingColumnMigration.RATING_FIELD,
                value);
    }
}
