package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.lenient;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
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
import com.daquv.quvi.entity.Workflow;
import com.daquv.quvi.entity.WorkflowStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.workflow.GenerationInput;
import com.daquv.quvi.service.workflow.GenerationView;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — trace 를 좁히는 것은 호출자가 인자로 고를 때뿐이고, 고른 것만 돌아오며, 범위를 벗어난 값은
 * 보정하지 않고 거절한다. 메시지를 role 로 걸러도 번호는 원래 자리를 지켜 이어 읽기가 어긋나지 않는다.
 *
 * <p>걸러 낸 것을 에러 없이 조용히 빼면 읽는 쪽은 그 자리에 아무것도 없었다고 믿는다 — 그래서 거절하는 쪽을 잠근다.
 *
 * Rule: TR-C8
 */
@ExtendWith(MockitoExtension.class)
class GetWorkflowTraceFiltersTest {

    private static final String WORKFLOW_ID = "wf-filter";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 11, 2, 9, 0);

    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private TraceReadService traceReadService;

    private AgentState state;
    private GetWorkflowTraceHandler handler;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId("operator");
        lenient().when(traceReadService.authorizeWorkflowForAgent(anyString(), anyString()))
                .thenReturn(Workflow.builder().workflowId(WORKFLOW_ID).userId("u1")
                        .workflowType(WorkflowType.NL2SQL).workflowStart(T0)
                        .workflowStatus(WorkflowStatus.completed).build());
        handler = new GetWorkflowTraceHandler(workflowTraceReader, traceReadService,
                new ReadBudget(1_000_000, TokenEstimator.fixed(1)));
        stub(
                gen("n1", "g1", 0, "{\"finishReason\":\"tool_calls\",\"thinking\":\"t1\",\"content\":\"c1\","
                        + "\"toolCalls\":[{\"name\":\"ExecuteSql\"}]}", "{\"in\":10}",
                        msg("user", "q"), msg("assistant", "a"), msg("tool", "rows")),
                gen("n2", "g2", 1, "{\"finishReason\":\"stop\",\"content\":\"c2\"}", "{\"in\":20}",
                        msg("user", "q2")));
    }

    @Test
    void llmCalls_returnsOnlyTheChosenCalls() throws Exception {
        JsonNode data = call(Map.of("workflowId", WORKFLOW_ID, "llmCalls", List.of("g2"), "prompt", Map.of("messages", "all")))
                .path("data");

        assertThat(data.path("llmCalls")).hasSize(1);
        assertThat(data.path("llmCalls").get(0).path("id").asText())
                .isEqualTo("g2");
        assertThat(data.path("index")).as("index 는 걸러도 모든 Node").hasSize(2);
    }

    @Test
    void llmCalls_outsideTheNodesRead_isRejectedNotIgnored() throws Exception {
        JsonNode response = call(Map.of("workflowId", WORKFLOW_ID, "node", "alpha",
                "llmCalls", List.of("g2")));

        assertThat(response.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(response.path("error").path("message").asText()).contains("g2");
    }

    @Test
    void role_keepsOnlyThoseMessages_atTheirOriginalIndex() throws Exception {
        JsonNode items = call(Map.of("workflowId", WORKFLOW_ID, "llmCalls", List.of("g1"),
                "prompt", Map.of("messages", "all", "role", List.of("tool")))).path("data").path("llmCalls").get(0)
                .path("prompt").path("messages").path("items");

        assertThat(items).hasSize(1);
        assertThat(items.get(0).path("index").asInt()).isEqualTo(2);
        assertThat(items.get(0).path("content").asText()).isEqualTo("rows");
    }

    @Test
    void role_withMessagesNone_isRejected() throws Exception {
        JsonNode response = call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "none", "role", List.of("tool"))));

        assertThat(response.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void role_outsideTheKnownRoles_isRejected() throws Exception {
        JsonNode response = call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("role", List.of("robot"))));

        assertThat(response.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void output_keepsOnlyThoseFieldsOfOutput() throws Exception {
        JsonNode output = call(Map.of("workflowId", WORKFLOW_ID, "llmCalls", List.of("g1"),
                "prompt", Map.of("messages", "none"),
                "output", List.of("finishReason", "toolCalls"))).path("data").path("llmCalls").get(0)
                .path("output");

        assertThat(output.fieldNames()).toIterable().containsExactly("finishReason", "toolCalls");
    }

    @Test
    void parts_returnsOnlyTheNamedPart() throws Exception {
        JsonNode promptOnly = call(Map.of("workflowId", WORKFLOW_ID, "llmCalls", List.of("g1"),
                "parts", List.of("prompt"))).path("data").path("llmCalls").get(0);
        assertThat(promptOnly.has("prompt")).isTrue();
        assertThat(promptOnly.has("output")).isFalse();

        JsonNode outputOnly = call(Map.of("workflowId", WORKFLOW_ID, "llmCalls", List.of("g1"),
                "parts", List.of("output"))).path("data").path("llmCalls").get(0);
        assertThat(outputOnly.has("output")).isTrue();
        assertThat(outputOnly.has("prompt")).isFalse();
    }

    @Test
    void parts_leavingOutWhatPromptOrOutputNarrows_isRejected() throws Exception {
        JsonNode promptGiven = call(Map.of("workflowId", WORKFLOW_ID, "parts", List.of("output"),
                "prompt", Map.of("messages", "all")));
        JsonNode outputGiven = call(Map.of("workflowId", WORKFLOW_ID, "parts", List.of("prompt"),
                "output", List.of("content")));

        assertThat(promptGiven.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(promptGiven.path("error").path("message").asText()).contains("parts");
        assertThat(outputGiven.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(outputGiven.path("error").path("message").asText()).contains("parts");
    }

    @Test
    void workflowIdAlone_returnsCoordinatesWithTokenUsage_andNoBodies() throws Exception {
        JsonNode data = call(Map.of("workflowId", WORKFLOW_ID)).path("data");

        assertThat(data.has("llmCalls")).isFalse();
        assertThat(data.has("next")).isFalse();
        assertThat(data.path("bodies").asText()).contains("node or llmCalls");
        assertThat(data.path("index")).hasSize(2);
        assertThat(data.path("index").get(1).path("llmCalls").get(0).path("tokenUsage").path("in").asInt())
                .isEqualTo(20);
    }

    @Test
    void anyReadArgument_returnsBodies() throws Exception {
        JsonNode data = call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("role", List.of("user")))).path("data");

        assertThat(data.path("llmCalls")).isNotEmpty();
        assertThat(data.has("bodies")).isFalse();
    }

    // ── 준비물 ──

    private JsonNode call(Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("getWorkflowTrace", handler.execute(state, "getWorkflowTrace", args)));
    }

    private static Map<String, Object> msg(String role, String content) {
        return Map.of("role", role, "content", content);
    }

    private void stub(Fixture... fixtures) {
        List<Node> nodes = new ArrayList<>();
        Map<String, GenerationView> views = new HashMap<>();
        for (Fixture f : fixtures) {
            nodes.add(f.node());
            views.put(f.generationId(), f.view());
        }
        lenient().when(workflowTraceReader.nodesOf(WORKFLOW_ID)).thenReturn(nodes);
        views.forEach((id, v) -> lenient().when(workflowTraceReader.viewOf(id)).thenReturn(v));
    }

    private record Fixture(Node node, String generationId, GenerationView view) {}

    @SafeVarargs
    private static Fixture gen(String nodeId, String generationId, int minute, String output, String tokenUsage,
            Map<String, Object>... messages) {
        GenerationView view = new GenerationView(GenerationView.STRUCTURED,
                new GenerationInput(null, List.of(messages), List.of(), null, null), output, null);
        Node node = Node.builder().nodeId(nodeId).nodeName((minute == 0 ? "alpha" : "beta") + " - step")
                .nodeStart(T0.plusMinutes(minute)).nodeStatus(Node.NodeStatus.completed)
                .generations(List.of(Generation.builder().id(generationId).model("m")
                        .generationStart(T0.plusMinutes(minute)).tokenUsage(tokenUsage).build()))
                .build();
        return new Fixture(node, generationId, view);
    }
}
