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

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 사용자가 멈춘 turn 이라는 표시가 text_store 칸에서 turn 행의 컬럼으로 옮겨질 때, 배포에 남아 있던 표시는 기동
 * 한 번으로 그 turn 의 행에 서고(멈추지 않은 turn 은 그대로), 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class WorkflowUserStoppedColumnMigrationTest extends BaseIntegrationTest {

    @Autowired private WorkflowUserStoppedColumnMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(WorkflowUserStoppedColumnMigration.MARKER_ID);
    }

    @Test
    void aStoredMarkLandsOnItsOwnTurnsRow() {
        String stopped = newWorkflow("wf-stopped-mig-1");
        String plain = newWorkflow("wf-stopped-mig-2");
        old(stopped);

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(isStopped(stopped)).isTrue();
        assertThat(isStopped(plain)).isFalse();
        assertThat(workflowRepository.findUserStoppedIdsAmong(List.of(stopped, plain))).containsExactly(stopped);
        assertThat(startupCorrections.existsById(WorkflowUserStoppedColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aFinishedRunReadsNothing() {
        String late = newWorkflow("wf-stopped-mig-3");

        migration.run(null);
        old(late);
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(isStopped(late)).isFalse();
    }

    private boolean isStopped(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId).orElseThrow().isUserStopped();
    }

    private String newWorkflow(String workflowId) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId)
                .workflowStatus(WorkflowStatus.canceled).workflowStart(LocalDateTime.now()).build());
        return workflowId;
    }

    private void old(String workflowId) {
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId,
                WorkflowUserStoppedColumnMigration.USER_STOPPED_FIELD, "true");
    }
}
