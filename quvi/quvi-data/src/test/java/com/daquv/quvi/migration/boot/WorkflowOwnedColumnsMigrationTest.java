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
 * Purpose: invariant — turn 이 만든 보고서·다룬 보고서·Column Label 을 정한 SQL 항목 번호가 text_store 칸에서 turn 행의 컬럼으로
 * 옮겨질 때, 배포에 남아 있던 값은 기동 한 번으로 그 turn 의 행에 서고 옛 칸은 사라지며, 새 코드가 먼저 쓴 값은 덮이지 않고, 끝 표시가
 * 선 뒤에는 다시 읽지 않는다.
 *
 * Rule: DL-A2
 */
class WorkflowOwnedColumnsMigrationTest extends BaseIntegrationTest {

    private static final TextStoreEntityType TYPE = TextStoreEntityType.WORKFLOW;

    @Autowired private WorkflowOwnedColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(WorkflowOwnedColumnsMigration.MARKER_ID);
    }

    @Test
    void storedValuesLandOnTheirOwnTurnsRowAndTheOldFieldsGo() {
        String made = newWorkflow("wf-owned-mig-1");
        String subject = newWorkflow("wf-owned-mig-2");
        String labels = newWorkflow("wf-owned-mig-3");
        old(made, WorkflowOwnedColumnsMigration.MADE_FIELD, "41");
        old(made, WorkflowOwnedColumnsMigration.SUBJECT_FIELD, "report:41");
        old(subject, WorkflowOwnedColumnsMigration.SUBJECT_FIELD, "report:42");
        old(labels, WorkflowOwnedColumnsMigration.LABELS_INDEX_FIELD, "2");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        Workflow madeRow = workflowRepository.findByWorkflowId(made).orElseThrow();
        assertThat(madeRow.getMadeReportId()).isEqualTo(41L);
        assertThat(madeRow.getSubjectReportId()).isEqualTo(41L);
        Workflow subjectRow = workflowRepository.findByWorkflowId(subject).orElseThrow();
        assertThat(subjectRow.getMadeReportId()).isNull();
        assertThat(subjectRow.getSubjectReportId()).isEqualTo(42L);
        assertThat(workflowRepository.findByWorkflowId(labels).orElseThrow().getDecidedLabelsIndex()).isEqualTo(2);
        assertThat(textStoreService.read(TYPE, made, WorkflowOwnedColumnsMigration.MADE_FIELD)).isNull();
        assertThat(textStoreService.read(TYPE, subject, WorkflowOwnedColumnsMigration.SUBJECT_FIELD)).isNull();
        assertThat(textStoreService.read(TYPE, labels, WorkflowOwnedColumnsMigration.LABELS_INDEX_FIELD)).isNull();
        assertThat(startupCorrections.existsById(WorkflowOwnedColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aValueTheNewCodeWroteFirstIsKeptAndAnUnreadableOneIsDropped() {
        String written = newWorkflow("wf-owned-mig-4");
        String unreadable = newWorkflow("wf-owned-mig-5");
        workflowRepository.recordMadeReport(written, 77L);
        old(written, WorkflowOwnedColumnsMigration.MADE_FIELD, "41");
        old(unreadable, WorkflowOwnedColumnsMigration.SUBJECT_FIELD, "draft:9");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(workflowRepository.findByWorkflowId(written).orElseThrow().getMadeReportId()).isEqualTo(77L);
        assertThat(workflowRepository.findByWorkflowId(unreadable).orElseThrow().getSubjectReportId()).isNull();
        assertThat(textStoreService.read(TYPE, unreadable, WorkflowOwnedColumnsMigration.SUBJECT_FIELD)).isNull();
    }

    @Test
    void aFinishedRunReadsNothing() {
        String late = newWorkflow("wf-owned-mig-6");

        migration.run(null);
        old(late, WorkflowOwnedColumnsMigration.LABELS_INDEX_FIELD, "1");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(workflowRepository.findByWorkflowId(late).orElseThrow().getDecidedLabelsIndex()).isNull();
    }

    private String newWorkflow(String workflowId) {
        workflowRepository.saveAndFlush(Workflow.builder().workflowId(workflowId)
                .workflowStatus(WorkflowStatus.completed).workflowStart(LocalDateTime.now()).build());
        return workflowId;
    }

    private void old(String workflowId, String field, String value) {
        textStoreService.write(TYPE, workflowId, field, value);
    }
}
