package com.daquv.quvi.service.workflow;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.config.InstanceIdProvider;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.WorkflowRepository;

/**
 * Purpose: invariant — 제출된 workflow 는 한 번만 가져가지고(가져가면 시작 시각이 지금으로 옮겨져 오래 줄 선 것이 죽은 것으로
 * 읽히지 않는다), 죽은 owner 의 workflow 도 그 owner 쌍(instance id + boot id)이 그대로일 때만 한 번 인수된다. 시스템이 정한 상태·owner 를 DB 가 지킨다.
 *
 * Rule: DEP-D17
 */
class WorkflowSubmissionAndTakeOverTest extends BaseIntegrationTest {

    @Autowired private WorkflowService workflowService;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private InstanceIdProvider instanceId;

    @Test
    void 제출은_pending_행으로_남고_한_번만_가져가지며_시작_시각이_지금으로_옮겨진다() {
        workflowService.submitPending("wf-sub-1", "u1", 1L, "", WorkflowType.SURVEY_ANSWER);
        Workflow submitted = workflowRepository.findByWorkflowId("wf-sub-1").orElseThrow();
        submitted.setWorkflowStart(LocalDateTime.now().minusHours(3));
        workflowRepository.saveAndFlush(submitted);

        assertThat(submitted.getWorkflowStatus()).isEqualTo(WorkflowStatus.pending);
        assertThat(submitted.getOwnerInstance()).isNull();

        assertThat(workflowService.claimPending("wf-sub-1")).isTrue();
        assertThat(workflowService.claimPending("wf-sub-1")).isFalse();

        Workflow claimed = workflowRepository.findByWorkflowId("wf-sub-1").orElseThrow();
        assertThat(claimed.getWorkflowStatus()).isEqualTo(WorkflowStatus.active);
        assertThat(claimed.getOwnerInstance()).isEqualTo(instanceId.get());
        assertThat(claimed.getWorkflowStart()).isAfter(LocalDateTime.now().minusMinutes(1));
    }

    @Test
    void 죽은_owner_의_workflow_는_owner_가_그대로일_때만_한_번_인수된다() {
        save("wf-take-1", "quvi-dead", WorkflowStatus.active);

        assertThat(workflowService.takeOver("wf-take-1", "quvi-dead", null)).isTrue();
        assertThat(workflowService.takeOver("wf-take-1", "quvi-dead", null)).isFalse()
                .as("인수한 뒤에는 owner 가 달라져 같은 죽은 owner 를 보고 온 호출이 진다");
        Workflow taken = workflowRepository.findByWorkflowId("wf-take-1").orElseThrow();
        assertThat(taken.getOwnerInstance()).isEqualTo(instanceId.get());
        assertThat(taken.getOwnerBootId()).isEqualTo(instanceId.bootId());
    }

    @Test
    void 소유자는_instance_id_와_boot_id_의_쌍이라_같은_instance_id_의_다른_process_를_본_호출은_진다() {
        save("wf-take-pair", "quvi-shared", WorkflowStatus.active);
        Workflow w = workflowRepository.findByWorkflowId("wf-take-pair").orElseThrow();
        w.setOwnerBootId("boot-live");
        workflowRepository.saveAndFlush(w);

        assertThat(workflowService.takeOver("wf-take-pair", "quvi-shared", "boot-dead")).isFalse();
        assertThat(workflowService.takeOver("wf-take-pair", "quvi-shared", null)).isFalse();
        assertThat(workflowService.takeOver("wf-take-pair", "quvi-shared", "boot-live")).isTrue();
    }

    @Test
    void owner_를_적지_않은_옛_행도_인수되고_종료된_행은_인수되지_않는다() {
        save("wf-take-null", null, WorkflowStatus.active);
        save("wf-take-done", "quvi-dead", WorkflowStatus.completed);

        assertThat(workflowService.takeOver("wf-take-null", null, null)).isTrue();
        assertThat(workflowService.takeOver("wf-take-done", "quvi-dead", null)).isFalse();
    }

    private void save(String id, String owner, WorkflowStatus status) {
        workflowRepository.save(Workflow.builder().workflowId(id).userId("u1")
                .workflowStart(LocalDateTime.now().minusMinutes(30)).workflowStatus(status)
                .workflowType(WorkflowType.SURVEY_ANSWER).ownerInstance(owner).build());
    }
}
