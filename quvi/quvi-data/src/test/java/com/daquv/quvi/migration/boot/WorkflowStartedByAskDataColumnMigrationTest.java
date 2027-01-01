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

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — 데이터 표면의 AskData 로 시작한 turn 이라는 표시가 text_store 칸에서 turn 행의 컬럼으로 옮겨질 때, 배포에
 * 남아 있던 표시는 기동 한 번으로 그 turn 의 행에 서고(표시가 없거나 다른 값인 turn 은 그대로), 끝 표시가 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class WorkflowStartedByAskDataColumnMigrationTest extends BaseIntegrationTest {

    @Autowired private WorkflowStartedByAskDataColumnMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(WorkflowStartedByAskDataColumnMigration.MARKER_ID);
    }

    @Test
    void aStoredMarkLandsOnItsOwnTurnsRow() {
        String askData = newWorkflow("wf-askdata-mig-1");
        String plain = newWorkflow("wf-askdata-mig-2");
        String other = newWorkflow("wf-askdata-mig-3");
        old(askData, WorkflowStartedByAskDataColumnMigration.ENTRY_ASK_DATA);
        old(other, "chat");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(workflowRepository.existsByWorkflowIdAndStartedByAskDataTrue(askData)).isTrue();
        assertThat(workflowRepository.existsByWorkflowIdAndStartedByAskDataTrue(plain)).isFalse();
        assertThat(workflowRepository.existsByWorkflowIdAndStartedByAskDataTrue(other)).isFalse();
        assertThat(workflowRepository.findByWorkflowId(askData).orElseThrow().isStartedByAskData()).isTrue();
        assertThat(startupCorrections.existsById(WorkflowStartedByAskDataColumnMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aFinishedRunReadsNothing() {
        String late = newWorkflow("wf-askdata-mig-4");

        migration.run(null);
        old(late, WorkflowStartedByAskDataColumnMigration.ENTRY_ASK_DATA);
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(workflowRepository.existsByWorkflowIdAndStartedByAskDataTrue(late)).isFalse();
    }

    private String newWorkflow(String workflowId) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId)
                .workflowStatus(WorkflowStatus.completed).workflowStart(LocalDateTime.now()).build());
        return workflowId;
    }

    private void old(String workflowId, String value) {
        textStoreService.write(TextStoreEntityType.WORKFLOW, workflowId,
                WorkflowStartedByAskDataColumnMigration.ENTRY_FIELD, value);
    }
}
