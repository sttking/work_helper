package com.daquv.quvi.service.workflow;

import com.daquv.quvi.dto.nl2sql.SqlAttempt;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.NodeRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.nl2sql.Nl2sqlResultStorageService;
import com.daquv.quvi.service.sql.mask.MaskedValueRegistry;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — Hide from everyone 컬럼에 닿은 turn 의 ExecuteSql 시도 기록(문장·DB 오류 문구)은 원본이 아니라 그 turn 의
 * 치환본으로 남는다. Trace 에 보이는 이 기록은 원본으로 되읽는 곳이 없으므로 at-rest 암호화가 아니라 가려서 적는다.
 * Rule: DM-I2
 */
class SqlAttemptsWrittenMaskedTest {

    private static final String WORKFLOW_ID = "wf-1";
    private static final String RRN = "8801011234567";

    @Test
    void attemptRecordsAreStoredAsTheTurnsMaskedCopy() {
        Map<String, String> written = new HashMap<>();
        TextStoreService textStore = mock(TextStoreService.class);
        doAnswer(inv -> written.put(inv.getArgument(2), inv.getArgument(3)))
                .when(textStore).write(any(TextStoreEntityType.class), anyString(), anyString(), anyString());
        NodeRepository nodes = mock(NodeRepository.class);
        when(nodes.findByWorkflowIdWithGenerations(WORKFLOW_ID)).thenReturn(List.of());
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        when(workflows.findByWorkflowId(WORKFLOW_ID)).thenReturn(Optional.empty());
        MaskedValueRegistry masks = new MaskedValueRegistry();
        masks.restore(WORKFLOW_ID, true, Map.of(RRN, "*************"));

        new WorkflowProfileRecorder(workflows, nodes, textStore, masks, mock(Nl2sqlResultStorageService.class)).record(WORKFLOW_ID, List.of(
                new SqlAttempt("SELECT * FROM customer WHERE rrn = '" + RRN + "'", 12L, 0, null, null),
                new SqlAttempt("SELECT CAST(rrn AS INTEGER) FROM customer", 3L, null,
                        "invalid input syntax for type integer: \"" + RRN + "\"", null)), null);

        assertThat(written.get(WorkflowProfileRecorder.SQL_ATTEMPTS_FIELD))
                .isNotNull()
                .doesNotContain(RRN)
                .contains("*************")
                .contains("invalid input syntax for type integer");
    }
}
