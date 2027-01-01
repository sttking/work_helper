package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 사람이 멈춘(canceled) turn 은 정상 종료이므로, 정리는 completed·error turn 과 같은 기한이 지나면
 *          그 turn 을 거둔다. 기한 안의 canceled turn 은 남긴다.
 */
class WorkflowPurgeReapsCanceledTurnTest extends BaseIntegrationTest {

    @Autowired
    private WorkflowPurgeScheduler scheduler;
    @Autowired
    private WorkflowRepository workflowRepository;

    @Test
    void anExpiredCanceledTurnIsReapedLikeACompletedOne() {
        String expired = turn("wf-cleanup-canceled-old", WorkflowType.QUVI_BOT, LocalDateTime.now().minusDays(60));
        String recent = turn("wf-cleanup-canceled-new", WorkflowType.BOT_TEST, LocalDateTime.now().minusHours(1));

        scheduler.cleanupExpiredWorkflowData();

        assertThat(workflowRepository.existsById(expired)).isFalse();
        assertThat(workflowRepository.existsById(recent)).isTrue();
    }

    private String turn(String workflowId, String workflowType, LocalDateTime start) {
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId)
                .userId("u-cleanup")
                .workflowType(workflowType)
                .workflowStart(start)
                .workflowStatus(WorkflowStatus.canceled)
                .build());
        return workflowId;
    }
}
