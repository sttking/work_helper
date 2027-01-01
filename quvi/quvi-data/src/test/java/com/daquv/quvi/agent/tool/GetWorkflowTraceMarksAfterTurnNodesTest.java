package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.Generation;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.NodeType;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — turn 이 답한 뒤 그 turn 을 읽은 호출의 Node 는 agent 의 trace 목록에서도 화면과 같은 판정으로
 * 표시된다. 판정은 이름으로 하며, 그 호출이 turn 이 끝나기 전에 시작해 먼저 끝나도 표시는 같다 — 빠지면 agent 는 시작 시각으로
 * 가르다가 그 호출의 토큰을 turn 의 것으로 센다.
 *
 * Rule: TR-I21
 */
@ExtendWith(MockitoExtension.class)
class GetWorkflowTraceMarksAfterTurnNodesTest {

    private static final String WORKFLOW_ID = "wf-reviewed";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 30, 9, 0);

    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private TraceReadService traceReadService;

    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId("operator");
        given(traceReadService.authorizeWorkflowForAgent(anyString(), anyString()))
                .willReturn(Workflow.builder().workflowId(WORKFLOW_ID).userId("u1")
                        .workflowType(WorkflowType.NL2SQL).workflowStart(T0).workflowEnd(T0.plusSeconds(30))
                        .workflowStatus(WorkflowStatus.completed).build());
        // label review 는 turn 이 끝나기 직전에 시작해 turn 보다 먼저 끝났다
        given(workflowTraceReader.nodesOf(WORKFLOW_ID)).willReturn(List.of(
                node("n1", "sqlGeneration", T0.plusSeconds(5), T0.plusSeconds(20), "g1"),
                node("n2", NodeType.LABEL_REVIEW.getNodeName(), T0.plusSeconds(25), T0.plusSeconds(28),
                        "g2")));
    }

    @Test
    void theIndexMarksTheNodeThatReadTheFinishedTurn_byItsNameNotItsTimes() throws Exception {
        JsonNode index = trace().path("index");

        assertThat(index).hasSize(2);
        assertThat(index.get(0).has("afterTurn")).isFalse();
        assertThat(index.get(1).path("node").asText()).isEqualTo("labelReview");
        assertThat(index.get(1).path("afterTurn").asBoolean()).isTrue();
    }

    private JsonNode trace() throws Exception {
        GetWorkflowTraceHandler handler = new GetWorkflowTraceHandler(workflowTraceReader, traceReadService,
                new ReadBudget(1_000_000, TokenEstimator.fixed(1)));
        return JsonMappers.DEFAULT.readTree(whenSuccess("getWorkflowTrace", handler.execute(state, "getWorkflowTrace",
                Map.of("workflowId", WORKFLOW_ID)))).path("data");
    }

    private static Node node(String id, String name, LocalDateTime start, LocalDateTime end, String generationId) {
        return Node.builder().nodeId(id).nodeName(name).nodeStart(start).nodeEnd(end)
                .nodeStatus(Node.NodeStatus.completed)
                .generations(List.of(Generation.builder().id(generationId).model("m").generationStart(start)
                        .tokenUsage("{\"total\":100}").build()))
                .build();
    }
}
