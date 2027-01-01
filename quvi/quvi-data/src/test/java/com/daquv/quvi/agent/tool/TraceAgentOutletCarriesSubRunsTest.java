package com.daquv.quvi.agent.tool;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.dto.trace.TracePage;
import com.daquv.quvi.dto.trace.TraceWorkflowDto;
import com.daquv.quvi.dto.trace.WorkflowTraceDto;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.trace.TraceReading;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — 실행 기록을 agent 에게 내는 도구는 화면이 보이는 부모·하위 발화를 같이 준다: 발화 하나를 열면
 * 하위 발화의 id 와 그것이 붙는 Node, 하위 발화를 열면 부모 id, 발화 목록의 행에는 그 행의 하위 발화. 표현은 화면과
 * 갈려도 되지만 사실은 하나여야 한다 — 빠지면 하위 발화는 사람에게만 보이고 agent 는 id 를 이미 알 때만 닿는다.
 *
 * Rule: UX-A1
 */
@ExtendWith(MockitoExtension.class)
class TraceAgentOutletCarriesSubRunsTest {

    private static final String PARENT_ID = "wf-parent";
    private static final String CHILD_ID = "wf-child";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 9, 16, 10, 0);

    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private TraceReadService traceReadService;

    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId("operator");
    }

    @Test
    void theTraceOfAParentNamesItsSubRunsAndTheNodeEachStartedUnder() throws Exception {
        given(traceReadService.authorizeWorkflowForAgent(anyString(), eq(PARENT_ID))).willReturn(workflow(PARENT_ID));
        given(traceReadService.spawnForAgent(anyString(), eq(PARENT_ID))).willReturn(new TraceReadService.Spawn(null,
                List.of(new WorkflowTraceDto.ChildDto(CHILD_ID, "지난달 매출", "completed", T0.plusSeconds(5),
                        T0.plusSeconds(20)))));
        given(traceReadService.readingOf(any(), anyList(), anyList()))
                .willReturn(new TraceReading(Set.of(), List.of(), null, Map.of(CHILD_ID, "node-orchestrator-2"), null));

        JsonNode data = trace(PARENT_ID);

        assertThat(data.has("parentWorkflowId")).isFalse();
        assertThat(data.path("subRuns")).hasSize(1);
        JsonNode subRun = data.path("subRuns").get(0);
        assertThat(subRun.path("workflowId").asText()).isEqualTo(CHILD_ID);
        assertThat(subRun.path("nodeId").asText()).isEqualTo("node-orchestrator-2");
        assertThat(subRun.path("status").asText()).isEqualTo("completed");
    }

    @Test
    void theTraceOfASubRunLinksBackToItsParent() throws Exception {
        given(traceReadService.authorizeWorkflowForAgent(anyString(), eq(CHILD_ID))).willReturn(workflow(CHILD_ID));
        given(traceReadService.spawnForAgent(anyString(), eq(CHILD_ID)))
                .willReturn(new TraceReadService.Spawn(PARENT_ID, List.of()));

        JsonNode data = trace(CHILD_ID);

        assertThat(data.path("parentWorkflowId").asText()).isEqualTo(PARENT_ID);
        assertThat(data.has("subRuns")).isFalse();
    }

    @Test
    void aListRowCarriesTheSubRunsThatTheListLeavesOutOfTheTopLevel() throws Exception {
        TraceWorkflowDto child = new TraceWorkflowDto(CHILD_ID, "NL2SQL", "kim", T0.plusSeconds(5),
                T0.plusSeconds(20), "completed", "지난달 매출", List.of());
        TraceWorkflowDto parent = new TraceWorkflowDto(PARENT_ID, "QUVI_BOT", "kim", T0, T0.plusMinutes(1),
                "completed", "매출 정리해 줘", List.of()).withSpawn(null, List.of(child.withSpawn(PARENT_ID, null)));
        given(traceReadService.listWorkflowsForAgent(anyString(), any(), any(), anyInt(), anyInt()))
                .willReturn(TracePage.of(List.of(parent), 0, 20, 1, null));

        JsonNode rows = JsonMappers.DEFAULT.readTree(new ListWorkflowsHandler(traceReadService)
                .execute(state, "listWorkflows", Map.of())).path("data").path("workflows");

        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).path("subRuns")).hasSize(1);
        assertThat(rows.get(0).path("subRuns").get(0).path("workflowId").asText()).isEqualTo(CHILD_ID);
    }

    private JsonNode trace(String workflowId) throws Exception {
        GetWorkflowTraceHandler handler = new GetWorkflowTraceHandler(workflowTraceReader, traceReadService,
                new ReadBudget(1024, TokenEstimator.fixed(1)));
        return JsonMappers.DEFAULT.readTree(whenSuccess("getWorkflowTrace", handler.execute(state, "getWorkflowTrace",
                Map.of("workflowId", workflowId)))).path("data");
    }

    private static Workflow workflow(String id) {
        return Workflow.builder().workflowId(id).userId("kim").workflowType("NL2SQL")
                .workflowStart(T0).workflowEnd(T0.plusMinutes(1)).workflowStatus(WorkflowStatus.completed).build();
    }
}
