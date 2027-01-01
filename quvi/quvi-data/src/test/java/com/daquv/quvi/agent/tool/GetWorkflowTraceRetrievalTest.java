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
import com.daquv.quvi.service.workflow.TurnRecords;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

/**
 * Purpose: invariant — a Workflow's response names, beside its index, each Semantic Layer search the turn made and who
 * chose its Expressions: a Decision Head or Provider Decision (threshold, how many it scored), or lexical search with the
 * reason a node set to judge fell back. retrieval=true returns the whole record, each candidate's probability included.
 * Expression Linking makes no LLM call, so without this the choice is visible on the Trace screen only. The record is a
 * turn record, not a Node: the index lists only the steps.
 *
 * Rule: TR-I23
 */
@ExtendWith(MockitoExtension.class)
class GetWorkflowTraceRetrievalTest {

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
    void theRetrievalRecordSaysWhoChoseEachSearchsExpressionsAndTheWholeReadGivesEveryProbability() throws Exception {
        given(workflowTraceReader.nodesOf(WORKFLOW_ID)).willReturn(List.of(node("a1", "sqlAgent")));
        String field = TurnRecords.field(TurnRecords.Kind.RETRIEVAL, T0);
        given(workflowTraceReader.records(WORKFLOW_ID, TurnRecords.Kind.RETRIEVAL))
                .willReturn(List.of(new TurnRecords.Entry(TurnRecords.Kind.RETRIEVAL, field, T0)));
        given(workflowTraceReader.recordForDisplay(WORKFLOW_ID, field, false)).willReturn("{\"calls\":["
                + "{\"domain\":\"expression\",\"site\":\"prompt\",\"candidates\":19,\"narrowed\":true,"
                + "\"delivered\":[{\"expr\":\"a\"},{\"expr\":\"b\"}],\"decision\":{\"backend\":\"HEAD\",\"headId\":9,"
                + "\"threshold\":0.02,\"probabilities\":{\"a\":0.9,\"b\":0.3,\"c\":0.001}}},"
                + "{\"domain\":\"expression\",\"site\":\"GetTableSchema\",\"candidates\":7,\"narrowed\":false,"
                + "\"decision\":{\"backend\":\"LEXICAL\",\"reason\":\"PROMPT_CHANGED\"}}]}");

        JsonNode data = JsonMappers.DEFAULT.readTree(whenSuccess("getWorkflowTrace", handler.execute(state, "getWorkflowTrace",
                Map.of("workflowId", WORKFLOW_ID)))).path("data");
        JsonNode index = data.path("index");

        assertThat(index).hasSize(1);
        JsonNode calls = data.path("retrieval").get(0).path("calls");
        assertThat(calls).hasSize(2);
        assertThat(calls.get(0).path("delivered").asInt()).isEqualTo(2);
        assertThat(calls.get(0).path("decision").path("backend").asText()).isEqualTo("HEAD");
        assertThat(calls.get(0).path("decision").path("judged").asInt()).isEqualTo(3);
        assertThat(calls.get(0).path("decision").has("probabilities")).as("the index stays small").isFalse();
        assertThat(calls.get(1).path("delivered").asInt()).as("not narrowed: every candidate").isEqualTo(7);
        assertThat(calls.get(1).path("decision").path("reason").asText()).isEqualTo("PROMPT_CHANGED");
        assertThat(row(index, "sqlAgent").has("calls")).isFalse();

        JsonNode read = JsonMappers.DEFAULT.readTree(whenSuccess("getWorkflowTrace", handler.execute(state, "getWorkflowTrace",
                Map.of("workflowId", WORKFLOW_ID, "retrieval", true)))).path("data");
        assertThat(read.path("retrieval").get(0).path("calls").get(0).path("decision").path("probabilities")
                .path("c").asDouble()).isEqualTo(0.001);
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
