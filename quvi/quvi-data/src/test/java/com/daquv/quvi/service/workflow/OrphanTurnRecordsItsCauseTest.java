package com.daquv.quvi.service.workflow;

import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.dto.trace.WorkflowFailure;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Purpose: invariant — 고아 정리로 error 가 된 turn 은 어느 정리 경로에서 끝났든 사유(분류와 오류 ID)를 남긴다. 정리하지
 * 못한(이미 끝난) turn 에는 사유를 덧쓰지 않고, 사유 쓰기가 실패해도 error 전이는 그대로다.
 *
 * Rule: TR-I19
 */
class OrphanTurnRecordsItsCauseTest {

    private static final String WF = "wf-orphan";

    private final WorkflowRepository workflowRepository = mock(WorkflowRepository.class);
    private final TextStoreService textStoreService = mock(TextStoreService.class);
    private final Map<String, WorkflowFailure> failures = new HashMap<>();

    private WorkflowService workflowService;

    @BeforeEach
    void setUp() {
        workflowService = new WorkflowService(workflowRepository, textStoreService,
                mock(SettingService.class), mock(InstanceIdProvider.class));
        doAnswer(inv -> {
            failures.put(inv.getArgument(0), new WorkflowFailure(inv.getArgument(1), inv.getArgument(2),
                    inv.getArgument(3)));
            return 1;
        }).when(workflowRepository).recordFailure(anyString(), anyString(), any(), any());
    }

    @Test
    void aTurnTheOrphanCleanupEnds_recordsItsCause() {
        retirementWins(true);

        assertThat(workflowService.retireOrphan(WF)).isTrue();

        WorkflowFailure failure = failures.get(WF);
        assertThat(failure.category()).isEqualTo(WorkflowFailure.UNEXPECTED);
        assertThat(failure.errorId()).isEqualTo(WF);
    }

    @Test
    void aTurnAlreadyEndedElsewhere_keepsTheCauseItHas() {
        retirementWins(false);

        assertThat(workflowService.retireOrphan(WF)).isFalse();

        assertThat(failures).doesNotContainKey(WF);
    }

    @Test
    void aCauseThatFailsToWrite_stillEndsTheTurn() {
        retirementWins(true);
        doThrow(new IllegalStateException("db down"))
                .when(workflowRepository).recordFailure(anyString(), anyString(), any(), any());

        assertThat(workflowService.retireOrphan(WF)).isTrue();
    }

    private void retirementWins(boolean wins) {
        when(workflowRepository.compareAndSetStatus(eq(WF), eq(WorkflowStatus.active), eq(WorkflowStatus.error), any()))
                .thenReturn(wins ? 1 : 0);
    }
}
