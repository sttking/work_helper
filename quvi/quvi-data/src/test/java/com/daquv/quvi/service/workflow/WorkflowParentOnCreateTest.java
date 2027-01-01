package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 호출자가 알린 부모는 새 turn 의 행이 설 때 적힌다. quvi-data 에 없는 값은 그대로 받고(호출자만 아는 turn 일
 * 수 있다), quvi-data 에 있는 turn 이면 그 turn 의 사람이 호출자일 때만 받는다. 형식이 틀린 값은 거절하지 않고 무시한다 — 부모 기록은
 * 화면 보조라 질문을 막지 않는다. 기존 turn 을 잇는 재개는 부모를 바꾸지 않는다.
 *
 * Rule: TR-I18
 */
class WorkflowParentOnCreateTest extends BaseIntegrationTest {

    @Autowired private WorkflowService workflowService;
    @Autowired private WorkflowRepository workflowRepository;

    @Test
    void quvi_에_없는_부모는_그대로_받는다() {
        workflowService.createWorkflow("poc-a", "alice", "q", "NL2SQL", "caller-only-id");

        assertThat(parentOf("poc-a")).isEqualTo("caller-only-id");
    }

    @Test
    void quvi_에_있는_부모는_호출자의_turn_일_때만_받는다() {
        saveTurn("poc-own-parent", "alice");
        saveTurn("poc-other-parent", "bob");

        workflowService.createWorkflow("poc-b", "alice", "q", "NL2SQL", "poc-own-parent");
        workflowService.createWorkflow("poc-c", "alice", "q", "NL2SQL", "poc-other-parent");

        assertThat(parentOf("poc-b")).isEqualTo("poc-own-parent");
        assertThat(parentOf("poc-c")).isNull();
    }

    @Test
    void 형식이_틀린_부모는_무시하고_turn_은_선다() {
        workflowService.createWorkflow("poc-d", "alice", "q", "NL2SQL", "x".repeat(256));
        workflowService.createWorkflow("poc-e", "alice", "q", "NL2SQL", "has space");
        workflowService.createWorkflow("poc-f", "alice", "q", "NL2SQL", "한글");
        workflowService.createWorkflow("poc-g", "alice", "q", "NL2SQL", "poc-g");
        workflowService.createWorkflow("poc-h", "alice", "q", "NL2SQL", "  ");
        workflowService.createWorkflow("poc-j", "alice", "q", "NL2SQL", " padded-parent ");

        for (String id : new String[] {"poc-d", "poc-e", "poc-f", "poc-g", "poc-h", "poc-j"}) {
            assertThat(workflowRepository.findByWorkflowId(id)).as(id).isPresent();
            assertThat(parentOf(id)).as(id).isNull();
        }
    }

    @Test
    void 새_turn_을_세우는_초기화도_부모를_적고_기존_turn_의_재개는_바꾸지_않는다() {
        workflowService.initializeWorkflow("poc-i", "alice", null, "q", "NL2SQL", "first-parent", null);
        workflowService.initializeWorkflow("poc-i", "alice", null, "q2", "NL2SQL", "second-parent", null);

        assertThat(parentOf("poc-i")).isEqualTo("first-parent");
    }

    private String parentOf(String workflowId) {
        return workflowRepository.findByWorkflowId(workflowId).map(Workflow::getParentWorkflowId).orElse(null);
    }

    private void saveTurn(String id, String user) {
        workflowRepository.save(Workflow.builder().workflowId(id).userId(user)
                .workflowStart(LocalDateTime.now().minusMinutes(5)).workflowStatus(WorkflowStatus.completed)
                .workflowType("NL2SQL").build());
    }
}
