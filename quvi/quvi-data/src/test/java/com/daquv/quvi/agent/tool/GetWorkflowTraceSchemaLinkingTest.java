package com.daquv.quvi.agent.tool;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.entity.Node;
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — a Workflow's index names, for its schemaLinking Node, the Semantic Tables it chose and, when a
 * Decision Head chose them, how (backend, head, probabilities). A head makes no LLM call, so without this the Node has
 * nothing to open and the choice is visible on the Trace screen only.
 */
@ExtendWith(MockitoExtension.class)
class GetWorkflowTraceSchemaLinkingTest {

    private static final String WORKFLOW_ID = "wf-1";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 25, 16, 4);

    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private TraceReadService traceReadService;

    private GetWorkflowTraceHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new GetWorkflowTraceHandler(workflowTraceReader, traceReadService,
                new ReadBudget(4096, TokenEstimator.fixed(1)));
        state = new AgentState();
        state.setUserId("operator");
        given(traceReadService.authorizeWorkflowForAgent(anyString(), anyString())).willReturn(Workflow.builder()
                .workflowId(WORKFLOW_ID).userId("user1").workflowType(WorkflowType.NL2SQL).workflowStart(T0)
                .workflowStatus(WorkflowStatus.completed).build());
    }

    @Test
    void theSchemaLinkingRowCarriesTheChosenTablesAndHowTheyWereChosen() throws Exception {
        given(workflowTraceReader.nodesOf(WORKFLOW_ID)).willReturn(List.of(node("s1", "schemaLinking"),
                node("a1", "sqlAgent")));
        given(workflowTraceReader.nodeStateForDisplay(WORKFLOW_ID, "s1", false)).willReturn(
                "{\"selectedTables\":[\"SALES\"],\"decision\":{\"backend\":\"HEAD\",\"headId\":3,"
                        + "\"probabilities\":{\"SALES\":0.91,\"USERS\":0.02}},\"other\":1}");

        JsonNode index = JsonMappers.DEFAULT.readTree(whenSuccess("getWorkflowTrace", handler.execute(state, "getWorkflowTrace",
                Map.of("workflowId", WORKFLOW_ID)))).path("data").path("index");

        JsonNode linking = row(index, "schemaLinking");
        assertThat(linking.path("selectedTables").get(0).asText()).isEqualTo("SALES");
        assertThat(linking.path("decision").path("backend").asText()).isEqualTo("HEAD");
        assertThat(linking.path("decision").path("headId").asInt()).isEqualTo(3);
        assertThat(linking.has("other")).as("only the choice, not the whole state").isFalse();
        assertThat(row(index, "sqlAgent").has("selectedTables")).isFalse();
    }

    private static JsonNode row(JsonNode index, String node) {
        for (JsonNode r : index) {
            if (node.equals(r.path("node").asText())) {
                return r;
            }
        }
        throw new AssertionError("no " + node + " in " + index);
    }

    private static Node node(String id, String name) {
        return Node.builder().nodeId(id).nodeName(name).nodeStart(T0).nodeStatus(Node.NodeStatus.completed)
                .generations(List.of()).build();
    }
}
