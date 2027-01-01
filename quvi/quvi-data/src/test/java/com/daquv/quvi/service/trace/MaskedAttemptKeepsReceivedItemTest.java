package com.daquv.quvi.service.trace;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.dto.nl2sql.SqlAttempt;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService.ItemIndexEntry;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import com.daquv.quvi.service.workflow.WorkflowProfileRecorder;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;

/**
 * Purpose: invariant — 시도 기록이 Masking 치환본으로 적혀도 Trace 의 판독은 그 시도가 사용자가 받은 표의 결과 항목임을
 * 잃지 않는다. 결과 항목의 SQL 은 원본이라 치환된 시도 SQL 과 원문으로는 맞지 않으므로, 번호는 쓰는 시점에 정해진다.
 * Rule: WI-C15
 */
@ExtendWith(MockitoExtension.class)
class MaskedAttemptKeepsReceivedItemTest {

    private static final String WORKFLOW_ID = "wf-1";
    private static final String RRN = "8801011234567";
    private static final String SQL = "SELECT name FROM customer WHERE rrn = '" + RRN + "'";

    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private Nl2sqlResultStorageService nl2sqlResultStorageService;

    @InjectMocks private TraceReadService traceReadService;

    private final Workflow workflow = Workflow.builder().workflowId(WORKFLOW_ID)
            .workflowStart(LocalDateTime.of(2026, 1, 1, 10, 0)).workflowStatus(WorkflowStatus.completed).build();

    @BeforeEach
    void setUp() {
        when(nl2sqlResultStorageService.readItemIndex(WORKFLOW_ID))
                .thenReturn(List.of(new ItemIndexEntry(3, true, false, null, false, 1, null)));
        when(nl2sqlResultStorageService.readCanonicalSql(WORKFLOW_ID, 3)).thenReturn(SQL);
    }

    @Test
    void maskedLiteralAttemptStillPointsAtTheItemTheUserReceived() {
        MaskedValueRegistry masks = new MaskedValueRegistry();
        masks.restore(WORKFLOW_ID, true, Map.of(RRN, "*************"));

        String written = writeAttempts(masks, new SqlAttempt(SQL, 5L, 1, null, null));

        assertThat(written).doesNotContain(RRN);
        assertThat(receivedItems(written)).containsExactly(3);
    }

    @Test
    void restoreFailedTurnStillPointsAtTheItemTheUserReceived() {
        MaskedValueRegistry masks = new MaskedValueRegistry();
        masks.restore(WORKFLOW_ID, true, null);

        String written = writeAttempts(masks, new SqlAttempt(SQL, 5L, 1, null, null));

        assertThat(written).doesNotContain(RRN).contains(SensitiveMasker.RESTORE_FAILED_MARKER);
        assertThat(receivedItems(written)).containsExactly(3);
    }

    @Test
    void recordWrittenBeforeNumbersFallsBackToMatchingBySql() {
        String old = "[{\"sql\":\"" + SQL.replace("'", "\\u0027") + "\",\"execTimeMs\":5,\"rowCount\":1,"
                + "\"errorMessage\":null}]";

        assertThat(receivedItems(old)).containsExactly(3);
    }

    private String writeAttempts(MaskedValueRegistry masks, SqlAttempt... attempts) {
        Map<String, String> written = new HashMap<>();
        TextStoreService textStore = mock(TextStoreService.class);
        doAnswer(inv -> written.put(inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
        NodeRepository nodes = mock(NodeRepository.class);
        when(nodes.findByWorkflowIdWithGenerations(WORKFLOW_ID)).thenReturn(List.of());
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        when(workflows.findByWorkflowId(WORKFLOW_ID)).thenReturn(Optional.empty());

        new WorkflowProfileRecorder(workflows, nodes, textStore, masks, nl2sqlResultStorageService)
                .record(WORKFLOW_ID, List.of(attempts), null);
        return written.get(WorkflowProfileRecorder.SQL_ATTEMPTS_FIELD);
    }

    private List<Integer> receivedItems(String recorded) {
        when(workflowTraceReader.workflowText(WORKFLOW_ID, WorkflowProfileRecorder.SQL_ATTEMPTS_FIELD))
                .thenReturn(recorded);
        return traceReadService.readingOf(workflow, List.of()).attempts().stream()
                .map(TraceReading.AttemptReading::receivedItem).toList();
    }
}
