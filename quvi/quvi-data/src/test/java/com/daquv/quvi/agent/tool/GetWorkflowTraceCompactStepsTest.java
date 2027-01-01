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
 * Purpose: incident — 2026-10-10. agent turn 에서 GetTableSchema 응답을 붙이기 전 선압축이 돌아 이전 turn 의
 * 사실이 요약에서 빠졌는데, getWorkflowTrace 는 마지막 agent 반복 하나만 실어 trace 만 본 사람은 압축이 있었다는
 * 것도, 왜 돌았는지도, 응답이 얼마나 컸는지도 알 수 없었다 — 서버 로그를 grep 해서야 원인을 찾았다.
 *
 * <p>잠그는 주장: <b>압축은 Node 로 서서 시작 순서 안에 끼고, 왜 돌았는지와 전후 크기(node 상태), 접은 원문(압축 모델에
 * 들어간 messages), 요약(output)을 싣는다.</b> 압축이 없던 turn 에는 압축 Node 가 없다.
 *
 * Rule: TR-C8
 */
@ExtendWith(MockitoExtension.class)
class GetWorkflowTraceCompactStepsTest {

    private static final String WORKFLOW_ID = "wf-bot";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 10, 10, 22, 56);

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
        given(traceReadService.authorizeWorkflowForAgent(anyString(), anyString()))
                .willReturn(Workflow.builder()
                        .workflowId(WORKFLOW_ID)
                        .userId("hajkim")
                        .workflowType(WorkflowType.QUVI_BOT)
                        .workflowStart(T0)
                        .workflowStatus(WorkflowStatus.completed)
                        .build());
    }

    @Test
    void everyCompaction_isANode_inStartOrder_withItsReasonFoldedTextAndSummary() throws Exception {
        given(workflowTraceReader.nodesOf(WORKFLOW_ID)).willReturn(List.of(
                node("q1", "quviBot - LoadTools", 0, "g1"),
                node("q2", "quviBot - GetTableSchema", 2, "g2"),
                node("c1", "contextCompact", 3, "gc1"),
                node("q3", "quviBot", 4, "g3"),
                node("c2", "contextCompact", 5, "gc2")));
        given(workflowTraceReader.nodeStateForDisplay(WORKFLOW_ID, "c1", false)).willReturn(
                "{\"trigger\":{\"cause\":\"TOOL_RESULT_APPEND\",\"lastInputTokens\":7832,\"budgetTokens\":53913,"
                        + "\"pendingResultChars\":87691,\"pendingResultTokens\":87691,\"pendingResultRatio\":\"chars\"},"
                        + "\"strategy\":\"midTurn\",\"beforeChars\":14052,\"afterChars\":13021,\"outcome\":\"compacted\"}");
        given(workflowTraceReader.nodeStateForDisplay(WORKFLOW_ID, "c2", false)).willReturn(
                "{\"trigger\":{\"cause\":\"TURN_BOUNDARY\",\"lastInputTokens\":49637,\"budgetTokens\":53913},"
                        + "\"strategy\":\"turnBoundary\",\"outcome\":\"compacted\"}");
        given(workflowTraceReader.viewOf("g1")).willReturn(view("질문", "{\"finishReason\":\"tool_calls\"}"));
        given(workflowTraceReader.viewOf("g2")).willReturn(view("질문 2", "{\"finishReason\":\"tool_calls\"}"));
        given(workflowTraceReader.viewOf("g3")).willReturn(
                view("[이전 컨텍스트 요약 …]\n요약문", "{\"finishReason\":\"stop\"}"));
        given(workflowTraceReader.viewOf("gc1")).willReturn(
                view("[User]\n어제 확인한 사실\n\n[Tool Result]\n...", "{\"summary\":\"요약 1\"}"));
        given(workflowTraceReader.viewOf("gc2")).willReturn(view("[User]\n이번 turn 전체", "{\"summary\":\"요약 2\"}"));

        JsonNode nodes = call().path("data").path("llmCalls");

        // 시작 순서 그대로, 압축 Node 가 반복 사이에 낀다 — 어느 것도 빠지지 않는다
        assertThat(names(nodes)).containsExactly("quviBot - LoadTools", "quviBot - GetTableSchema",
                "contextCompact", "quviBot", "contextCompact");

        JsonNode pre = nodes.get(2);
        assertThat(pre.path("compaction").path("trigger").path("cause").asText()).isEqualTo("TOOL_RESULT_APPEND");
        assertThat(pre.path("compaction").path("trigger").path("pendingResultChars").asInt()).isEqualTo(87_691);
        assertThat(pre.path("compaction").path("beforeChars").asInt()).isEqualTo(14_052);
        assertThat(pre.path("prompt").path("messages").path("items").get(0).path("content").asText())
                .contains("어제 확인한 사실");
        assertThat(pre.path("output").path("summary").asText()).isEqualTo("요약 1");

        assertThat(nodes.get(4).path("compaction").path("trigger").path("cause").asText()).isEqualTo("TURN_BOUNDARY");
        // 압축 Node 가 아닌 반복에는 compaction 키가 없다
        assertThat(nodes.get(3).has("compaction")).isFalse();
    }

    @Test
    void noCompaction_meansNoCompactionNode() throws Exception {
        given(workflowTraceReader.nodesOf(WORKFLOW_ID)).willReturn(List.of(
                node("q1", "quviBot - LoadTools", 0, "g1"),
                node("q2", "quviBot", 1, "g2")));
        given(workflowTraceReader.viewOf("g1")).willReturn(view("질문", "{\"finishReason\":\"tool_calls\"}"));
        given(workflowTraceReader.viewOf("g2")).willReturn(view("질문", "{\"finishReason\":\"stop\"}"));

        JsonNode nodes = call().path("data").path("llmCalls");

        assertThat(names(nodes)).containsExactly("quviBot - LoadTools", "quviBot");
        assertThat(nodes.findValues("compaction")).isEmpty();
    }

    private static List<String> names(JsonNode nodes) {
        return nodes.findValuesAsText("node");
    }

    private static GenerationView view(String userMessage, String output) {
        GenerationInput input = new GenerationInput("시스템",
                List.of(Map.of("role", "user", "content", userMessage)), List.of(), null, null);
        return new GenerationView(GenerationView.STRUCTURED, input, output, null);
    }

    private static Node node(String id, String name, int minute, String generationId) {
        List<Generation> gens = generationId == null ? List.of() : List.of(Generation.builder()
                .id(generationId).model("gemini-3.5-flash-lite").generationStart(T0.plusMinutes(minute)).build());
        return Node.builder().nodeId(id).nodeName(name).nodeStart(T0.plusMinutes(minute))
                .nodeStatus(Node.NodeStatus.completed).generations(gens).build();
    }

    private JsonNode call() throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("getWorkflowTrace", handler.execute(
                state, "getWorkflowTrace", Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "new")))));
    }
}
