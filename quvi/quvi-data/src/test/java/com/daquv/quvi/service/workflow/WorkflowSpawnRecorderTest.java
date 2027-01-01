package com.daquv.quvi.service.workflow;

import com.daquv.quvi.BaseIntegrationTest;
import com.daquv.quvi.dto.trace.TraceFilter;
import com.daquv.quvi.dto.trace.TraceScope;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.repository.TraceQueryRepository;
import com.daquv.quvi.repository.WorkflowRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 부모가 적힌 발화는 목록의 최상위에서 빠지고 부모로 찾힌다. 부모가 없는 발화(MCP 직접 호출·기록 이전의
 * 옛 발화)와 부모가 quvi-data 에 없는 값(호출자만 아는 turn)인 발화는 그대로 최상위에 선다. 부모는 엔티티 저장이 덮지 못한다 —
 * 상태 전이가 옛 값으로 행을 쓰는 사이에도 적힌 부모가 남는다.
 *
 * Rule: TR-I18
 */
class WorkflowSpawnRecorderTest extends BaseIntegrationTest {

    @Autowired private WorkflowSpawnRecorder recorder;
    @Autowired private WorkflowRepository workflowRepository;
    @Autowired private WorkflowService workflowService;
    @Autowired private TraceQueryRepository traceQueryRepository;

    @Test
    void 하위는_부모로_찾히고_목록_최상위에서_빠진다() {
        String user = "spawn-user-" + System.nanoTime();
        save("p1", null, user, WorkflowStatus.completed);
        save("c1", "p1", user, WorkflowStatus.completed);
        save("direct", null, user, WorkflowStatus.completed);

        assertThat(recorder.parentOf("c1")).hasValue("p1");
        assertThat(recorder.parentOf("direct")).isEmpty();
        assertThat(recorder.childrenOf(List.of("p1"))).containsOnlyKeys("p1");
        assertThat(recorder.childrenOf(List.of("p1")).get("p1")).containsExactly("c1");
        assertThat(topLevel(user)).containsExactlyInAnyOrder("p1", "direct");
    }

    @Test
    void 부모가_quvi_에_없는_값이면_하위는_최상위에_선다() {
        String user = "spawn-ext-" + System.nanoTime();
        save("ext-kid", "caller-only-id", user, WorkflowStatus.completed);

        assertThat(topLevel(user)).containsExactly("ext-kid");
    }

    @Test
    void 상태_전이가_부모를_지우지_않는다() {
        save("keep-kid", "keep-p", "u", WorkflowStatus.active);

        workflowService.completeWorkflow("keep-kid");
        workflowService.markWorkflowError("keep-kid");

        assertThat(recorder.parentOf("keep-kid")).hasValue("keep-p");
    }

    private List<String> topLevel(String user) {
        TraceFilter mine = new TraceFilter(user, null, null, null, null, null, false, true, null, null);
        return traceQueryRepository.findWorkflows(mine, TraceScope.ALL, 0, 20).content().stream()
                .map(Workflow::getWorkflowId).toList();
    }

    private void save(String id, String parentId, String user, WorkflowStatus status) {
        LocalDateTime t0 = LocalDateTime.now().minusMinutes(10);
        workflowRepository.save(Workflow.builder().workflowId(id).parentWorkflowId(parentId).userId(user)
                .workflowStart(t0).workflowEnd(status == WorkflowStatus.completed ? t0.plusMinutes(5) : null)
                .workflowStatus(status).workflowType("NL2SQL").build());
    }
}
