package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.SupportCallLinkRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import com.daquv.quvi.service.workflow.SupportCallRecorder.Relation;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 만료 turn 을 지우는 쪽이 그 turn 의 Support Call 연결을 호출 쪽이든 대상 쪽이든 함께 지운다. 다른 turn
 *          끼리의 연결은 남긴다.
 *
 * Rule: DL-I5
 */
class WorkflowPurgeReapsSupportCallLinkTest extends BaseIntegrationTest {

    @Autowired private WorkflowPurgeScheduler scheduler;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private SupportCallRecorder recorder;
    @Autowired private SupportCallLinkRepository linkRepository;

    @Test
    void aReapedTurnTakesItsSupportCallLinksOnEitherSide() {
        String expired = turn("wf-link-expired", WorkflowType.QUVI_BOT, LocalDateTime.now().minusDays(60));
        String kept = turn("wf-link-kept", WorkflowType.QUVI_BOT, LocalDateTime.now().minusHours(1));
        recorder.record("call-about-expired", Relation.ABOUT, expired);
        recorder.record(expired, Relation.ABOUT, kept);
        recorder.record("call-about-kept", Relation.ABOUT, kept);

        scheduler.cleanupExpiredWorkflowData();

        assertThat(workflowRepository.existsById(expired)).isFalse();
        assertThat(linkRepository.findByCallWorkflowId("call-about-expired")).isEmpty();
        assertThat(linkRepository.findByCallWorkflowId(expired)).isEmpty();
        assertThat(recorder.callsOf(kept)).extracting(SupportCallRecorder.CallRef::workflowId)
                .containsExactly("call-about-kept");
    }

    private String turn(String workflowId, String workflowType, LocalDateTime start) {
        workflowRepository.save(Workflow.builder()
                .workflowId(workflowId)
                .userId("u-cleanup")
                .workflowType(workflowType)
                .workflowStart(start)
                .workflowStatus(WorkflowStatus.completed)
                .build());
        return workflowId;
    }
}
