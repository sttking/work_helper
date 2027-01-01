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
import com.daquv.quvi.repository.StartupCorrectionRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.workflow.WorkflowService;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 중단된 workflow 를 이어 간 횟수와 시각이 text_store 칸에서 turn 행의 컬럼으로 옮겨질 때, 배포에 남아 있던 값은
 * 기동 한 번으로 그 turn 의 행에 같은 값으로 서고(이어 간 적 없는 turn 은 비어 있는 그대로), 새 코드가 먼저 적은 값은 덮이지 않으며,
 * 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class WorkflowResumeColumnsMigrationTest extends BaseIntegrationTest {

    private static final LocalDateTime OLD_RESUMED_AT = LocalDateTime.of(2026, 11, 1, 9, 30, 15);

    @Autowired private WorkflowResumeColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private WorkflowService workflowService;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(WorkflowResumeColumnsMigration.MARKER_ID);
    }

    @Test
    void storedValuesLandOnTheirOwnTurnsRow() {
        String resumed = newWorkflow("wf-resume-mig-1");
        String plain = newWorkflow("wf-resume-mig-2");
        old(resumed, "1", OLD_RESUMED_AT.toString());

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(workflowService.resumeAttempts(resumed)).isEqualTo(1);
        assertThat(workflowService.resumedAt(resumed)).isEqualTo(OLD_RESUMED_AT);
        assertThat(workflowService.resumeAttempts(plain)).isZero();
        assertThat(workflowService.resumedAt(plain)).isNull();
        assertThat(startupCorrections.existsById(WorkflowResumeColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aValueTheNewCodeAlreadyWroteIsKeptAndAFinishedRunReadsNothing() {
        String written = newWorkflow("wf-resume-mig-3");
        String late = newWorkflow("wf-resume-mig-4");
        workflowService.recordResume(written);
        workflowService.recordResume(written);
        old(written, "5", OLD_RESUMED_AT.toString());

        migration.run(null);
        old(late, "1", OLD_RESUMED_AT.toString());
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(workflowService.resumeAttempts(written)).isEqualTo(2);
        assertThat(workflowService.resumedAt(written)).isAfter(OLD_RESUMED_AT);
        assertThat(workflowService.resumeAttempts(late)).isZero();
        assertThat(workflowService.resumedAt(late)).isNull();
    }

    private String newWorkflow(String workflowId) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId)
                .workflowStatus(WorkflowStatus.active).workflowStart(LocalDateTime.now()).build());
        return workflowId;
    }

    private void old(String workflowId, String count, String resumedAt) {
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId,
                WorkflowResumeColumnsMigration.RESUME_COUNT_FIELD, count);
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId,
                WorkflowResumeColumnsMigration.RESUMED_AT_FIELD, resumedAt);
    }
}
