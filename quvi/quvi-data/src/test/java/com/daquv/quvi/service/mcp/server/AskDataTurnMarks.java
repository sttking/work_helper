package com.daquv.quvi.service.mcp.server;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.repository.WorkflowRepository;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * turn 행을 DB 대신 메모리에 두는 {@link WorkflowRepository} — {@link AskDataStore} 를 세우는 test 가 쓴다. 실제처럼 표시와 기록은
 * 그 turn 행의 UPDATE 라 행이 없으면 0 을 돌려주고 아무것도 남기지 않는다 — test 는 {@link #begin} 으로 행을 먼저 세운다.
 */
final class AskDataTurnMarks {

    private AskDataTurnMarks() {
    }

    static WorkflowRepository inMemory() {
        Map<String, Workflow> rows = new ConcurrentHashMap<>();
        WorkflowRepository workflows = mock(WorkflowRepository.class);
        when(workflows.save(any(Workflow.class))).thenAnswer(call -> {
            Workflow row = call.getArgument(0);
            rows.put(row.getWorkflowId(), row);
            return row;
        });
        when(workflows.markStartedByAskData(anyString()))
                .thenAnswer(call -> update(rows, call.getArgument(0), row -> row.setStartedByAskData(true)));
        when(workflows.existsByWorkflowIdAndStartedByAskDataTrue(anyString()))
                .thenAnswer(call -> {
                    Workflow row = rows.get(call.<String>getArgument(0));
                    return row != null && row.isStartedByAskData();
                });
        when(workflows.recordFailure(anyString(), any(), any(), any()))
                .thenAnswer(call -> update(rows, call.getArgument(0), row -> {
                    row.setFailureCategory(call.getArgument(1));
                    row.setFailureMessage(call.getArgument(2));
                    row.setFailureErrorId(call.getArgument(3));
                }));
        when(workflows.findByWorkflowId(anyString()))
                .thenAnswer(call -> Optional.ofNullable(rows.get(call.<String>getArgument(0))));
        return workflows;
    }

    /** 그 turn 의 행을 세운다 — 실제로는 turn 을 연 쪽(registry·{@code WorkflowService})이 세운다. */
    static void begin(WorkflowRepository workflows, String workflowId) {
        workflows.save(Workflow.builder().workflowId(workflowId).build());
    }

    private static int update(Map<String, Workflow> rows, String workflowId, Consumer<Workflow> change) {
        Workflow row = rows.get(workflowId);
        if (row == null) {
            return 0;
        }
        change.accept(row);
        return 1;
    }
}
