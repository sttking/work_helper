package com.daquv.quvi.migration.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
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
import com.daquv.quvi.service.workflow.WorkflowProfileRecorder;
import com.daquv.quvi.service.workflow.WorkflowSignalRecorder;

import jakarta.persistence.EntityManager;

/**
 * Purpose: invariant — turn 의 실패 사유·AskData 종단 기록·재검토 표식이 text_store 칸에서 turn 행의 컬럼으로 옮겨질 때, 배포에
 * 남아 있던 값은 기동 한 번으로 그 turn 의 행에 서고 옛 칸은 사라지며, 새 코드가 먼저 쓴 값은 덮이지 않고, 컬럼 폭을 넘던 옛 표식은
 * 기동을 막지 않고 새 코드의 규칙대로 이어지며, 끝 표시가 선 뒤에는 다시 읽지 않는다. 구간별 소요시간은 text_store 에 남는다.
 *
 * Rule: DL-A2
 */
class WorkflowRecordColumnsMigrationTest extends BaseIntegrationTest {

    private static final TextStoreEntityType TYPE = TextStoreEntityType.WORKFLOW;

    @Autowired private WorkflowRecordColumnsMigration migration;
    @Autowired private TextStoreService textStoreService;
    @Autowired private StartupCorrectionRepository startupCorrections;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private EntityManager entityManager;

    @BeforeEach
    void setUp() {
        startupCorrections.deleteById(WorkflowRecordColumnsMigration.MARKER_ID);
    }

    @Test
    void storedRecordsLandOnTheirOwnTurnsRowAndTheOldFieldsGo() {
        String id = newWorkflow("wf-record-mig-1");
        old(id, WorkflowRecordColumnsMigration.FAILURE_FIELD,
                "{\"_schema\":1,\"category\":\"LLM_TIMEOUT\",\"message\":\"응답이 늦어 중단했습니다.\",\"errorId\":\"" + id + "\"}");
        old(id, WorkflowRecordColumnsMigration.ASK_DATA_RECORD_FIELD,
                "{\"state\":\"TASK_STATE_FAILED\",\"timestamp\":\"2026-11-14T00:00:00Z\",\"message\":\"실패했습니다.\","
                        + "\"userResponse\":false,\"errorCode\":\"USER_ACTION\"}");
        old(id, WorkflowRecordColumnsMigration.SIGNALS_FIELD, "no_data,retry:2");
        old(id, WorkflowProfileRecorder.PROFILE_FIELD, "{\"wall_clock_ms\":1200,\"nodes\":[]}");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        Workflow row = workflowRepository.findByWorkflowId(id).orElseThrow();
        assertThat(row.getFailureCategory()).isEqualTo("LLM_TIMEOUT");
        assertThat(row.getFailureMessage()).isEqualTo("응답이 늦어 중단했습니다.");
        assertThat(row.getFailureErrorId()).isEqualTo(id);
        assertThat(row.getAskDataState()).isEqualTo("TASK_STATE_FAILED");
        assertThat(row.getAskDataRecordedAt()).isNotNull();
        assertThat(row.getAskDataMessage()).isEqualTo("실패했습니다.");
        assertThat(row.getAskDataUserResponse()).isFalse();
        assertThat(row.getAskDataErrorCode()).isEqualTo("USER_ACTION");
        assertThat(row.getSignals()).isEqualTo("no_data,retry:2");
        for (String field : new String[] {WorkflowRecordColumnsMigration.FAILURE_FIELD,
                WorkflowRecordColumnsMigration.ASK_DATA_RECORD_FIELD, WorkflowRecordColumnsMigration.SIGNALS_FIELD}) {
            assertThat(textStoreService.read(TYPE, id, field)).isNull();
        }
        assertThat(textStoreService.read(TYPE, id, WorkflowProfileRecorder.PROFILE_FIELD))
                .as("소요시간은 text_store 에 남는다").isEqualTo("{\"wall_clock_ms\":1200,\"nodes\":[]}");
        assertThat(startupCorrections.existsById(WorkflowRecordColumnsMigration.MARKER_ID)).isTrue();
    }

    @Test
    void aValueTheNewCodeWroteFirstIsKeptAndAnUnreadableOneIsDropped() {
        String written = newWorkflow("wf-record-mig-2");
        String unreadable = newWorkflow("wf-record-mig-3");
        workflowRepository.recordSignals(written, "blocked");
        old(written, WorkflowRecordColumnsMigration.SIGNALS_FIELD, "no_data");
        old(unreadable, WorkflowRecordColumnsMigration.FAILURE_FIELD, "{not json");

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(workflowRepository.findByWorkflowId(written).orElseThrow().getSignals()).isEqualTo("blocked");
        assertThat(workflowRepository.findByWorkflowId(unreadable).orElseThrow().getFailureCategory()).isNull();
        assertThat(textStoreService.read(TYPE, unreadable, WorkflowRecordColumnsMigration.FAILURE_FIELD)).isNull();
    }

    @Test
    void anOldValueWiderThanItsColumnIsFittedNotRefused() {
        String id = newWorkflow("wf-record-mig-4");
        StringBuilder signals = new StringBuilder();
        for (int i = 0; i < 80; i++) {
            signals.append(i == 0 ? "" : ",").append(WorkflowSignalRecorder.NOT_RUN_PREFIX).append("NODE_").append(i);
        }
        old(id, WorkflowRecordColumnsMigration.SIGNALS_FIELD, signals.toString() + "," + signals);

        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        Workflow row = workflowRepository.findByWorkflowId(id).orElseThrow();
        assertThat(row.getSignals()).startsWith(WorkflowSignalRecorder.NOT_RUN_PREFIX + "NODE_0,");
        assertThat(row.getSignals().getBytes(StandardCharsets.UTF_8).length)
                .isLessThanOrEqualTo(Workflow.SIGNALS_MAX_BYTES);
    }

    @Test
    void aFinishedRunReadsNothing() {
        String late = newWorkflow("wf-record-mig-5");

        migration.run(null);
        old(late, WorkflowRecordColumnsMigration.SIGNALS_FIELD, "no_data");
        migration.run(null);
        entityManager.flush();
        entityManager.clear();

        assertThat(workflowRepository.findByWorkflowId(late).orElseThrow().getSignals()).isNull();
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
