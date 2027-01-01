package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.lenient;

import java.time.LocalDateTime;
import java.util.ArrayList;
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
 * Purpose: invariant — getWorkflowTrace 는 기록된 Node 와 Generation 을 하나도 빼지 않고 시작 순서로 싣는다. 반복 Node 라고
 * 줄이지 않고, 같은 루프의 직전 호출과 같은 메시지만 개수로 밝혀 덜어내며(기본), 반복되는 system prompt·tool 정의는 요약만
 * 싣고 글은 요청할 때만 싣는다.
 *
 * <p>이 주장이 무너지면 읽는 에이전트는 자기가 보지 못한 반복을 모른 채 추론한다 — 특히 압축이 이력을 다시 쓴 뒤에는
 * 마지막 반복의 대화로 앞 반복을 복원할 수 없다.
 *
 * Rule: TR-C8
 */
@ExtendWith(MockitoExtension.class)
class GetWorkflowTraceShowsEveryNodeTest {

    private static final String WORKFLOW_ID = "wf-loop";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 10, 28, 9, 0);

    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private TraceReadService traceReadService;

    private GetWorkflowTraceHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new GetWorkflowTraceHandler(workflowTraceReader, traceReadService,
                new ReadBudget(1_000_000, TokenEstimator.fixed(1)));
        state = new AgentState();
        state.setUserId("operator");
        given(traceReadService.authorizeWorkflowForAgent(anyString(), anyString()))
                .willReturn(Workflow.builder().workflowId(WORKFLOW_ID).sessionId("s-77").userId("u1")
                        .workflowType(WorkflowType.NL2SQL).workflowStart(T0)
                        .workflowStatus(WorkflowStatus.completed).build());
        lenient().when(workflowTraceReader.nodesOf(WORKFLOW_ID)).thenReturn(List.of(
                node("n1", "orchestrator - LoadTools", 0, "g1"),
                node("n2", "orchestrator - ExecuteSql", 1, "g2"),
                node("n3", "orchestrator", 2, "g3")));
        lenient().when(workflowTraceReader.viewOf("g1")).thenReturn(view("SYS", List.of("LoadTools"),
                List.of(msg("user", "질문")), "{\"finishReason\":\"tool_calls\"}"));
        lenient().when(workflowTraceReader.viewOf("g2")).thenReturn(view("SYS", List.of("LoadTools", "ExecuteSql"),
                List.of(msg("user", "질문"), msg("assistant", "로드합니다"), msg("tool", "Loaded")),
                "{\"finishReason\":\"tool_calls\"}"));
        lenient().when(workflowTraceReader.viewOf("g3")).thenReturn(view("SYS", List.of("LoadTools", "ExecuteSql"),
                List.of(msg("user", "질문"), msg("assistant", "로드합니다"), msg("tool", "Loaded"),
                        msg("assistant", "조회합니다"), msg("tool", "rows")),
                "{\"finishReason\":\"stop\",\"content\":\"끝\"}"));
    }

    @Test
    void everyIterationOfALoopIsShown_withItsOwnGenerationAndOutput() throws Exception {
        JsonNode data = call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "new"))).path("data");

        // "마지막 반복만" 이 아니다 — 세 반복 모두 Generation 과 output 이 있다
        JsonNode calls = data.path("llmCalls");
        assertThat(calls.findValuesAsText("node"))
                .containsExactly("orchestrator - LoadTools", "orchestrator - ExecuteSql", "orchestrator");
        for (JsonNode c : calls) {
            assertThat(c.has("output")).isTrue();
        }
        assertThat(data.path("sessionId").asText()).isEqualTo("s-77");
        assertThat(data.path("totalNodes").asInt()).isEqualTo(3);
        assertThat(data.path("next").isNull()).isTrue();
    }

    @Test
    void messagesDefaultToNewOnes_andSayHowManyWereLeftOut() throws Exception {
        JsonNode gens = generations(call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "new"))));

        // 첫 호출은 전부 새것, 둘째는 앞 1개가 같고, 셋째는 앞 3개가 같다
        assertThat(gens.get(0).path("prompt").path("messages").path("reused").asInt()).isZero();
        assertThat(gens.get(0).path("prompt").path("messages").path("items")).hasSize(1);
        assertThat(gens.get(1).path("prompt").path("messages").path("reused").asInt()).isEqualTo(1);
        assertThat(gens.get(1).path("prompt").path("messages").path("items").findValuesAsText("content"))
                .containsExactly("로드합니다", "Loaded");
        assertThat(gens.get(2).path("prompt").path("messages").path("total").asInt()).isEqualTo(5);
        assertThat(gens.get(2).path("prompt").path("messages").path("reused").asInt()).isEqualTo(3);
        assertThat(gens.get(2).path("prompt").path("messages").path("items").findValuesAsText("content"))
                .containsExactly("조회합니다", "rows");
        // 번호는 그 Generation 의 전체 목록에서의 자리다
        assertThat(gens.get(2).path("prompt").path("messages").path("items").get(0).path("index").asInt()).isEqualTo(3);
    }

    @Test
    void messagesAllReturnsEveryMessage_andNoneReturnsNone() throws Exception {
        JsonNode all = generations(call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "all"))));
        assertThat(all.get(2).path("prompt").path("messages").path("items")).hasSize(5);

        JsonNode none = generations(call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "none"))));
        assertThat(none.get(2).path("prompt").path("messages").path("items")).isEmpty();
        assertThat(none.get(2).path("prompt").path("messages").path("total").asInt()).isEqualTo(5);
        assertThat(none.get(2).has("output")).isTrue();
    }

    @Test
    void repeatedPartsAreSummarized_andTheirTextComesOnlyWhenAsked() throws Exception {
        JsonNode gens = generations(call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "new"))));

        JsonNode first = gens.get(0).path("prompt");
        assertThat(first.path("systemPrompt").path("chars").asInt()).isEqualTo(3);
        assertThat(first.path("systemPrompt").path("sameAsPrevious").asBoolean()).isFalse();
        assertThat(first.path("systemPrompt").has("text")).isFalse();
        assertThat(first.path("tools").path("added").findValuesAsText("")).isEmpty();
        assertThat(first.path("tools").path("added")).hasSize(1);
        assertThat(first.path("tools").has("definitions")).isFalse();

        // 둘째 호출: system prompt 는 같고, LoadTools 가 연 ExecuteSql 이 이번에 더해졌다
        JsonNode second = gens.get(1).path("prompt");
        assertThat(second.path("systemPrompt").path("sameAsPrevious").asBoolean()).isTrue();
        assertThat(second.path("tools").path("added").get(0).asText()).isEqualTo("ExecuteSql");

        JsonNode withText = generations(call(Map.of("workflowId", WORKFLOW_ID,
                "prompt", Map.of("include", List.of("systemPrompt", "toolDefinitions"))))).get(1).path("prompt");
        assertThat(withText.path("systemPrompt").path("text").asText()).isEqualTo("SYS");
        assertThat(withText.path("tools").path("definitions")).hasSize(2);
    }

    @Test
    void nodeNameFilter_matchesTheLoopByBase_andRejectsAnUnknownNameWithTheRecordedOnes() throws Exception {
        JsonNode filtered = call(Map.of("workflowId", WORKFLOW_ID, "node", "ORCHESTRATOR")).path("data");
        assertThat(filtered.path("matchedNodes").asInt()).isEqualTo(3);
        assertThat(filtered.path("totalNodes").asInt()).isEqualTo(3);

        JsonNode unknown = call(Map.of("workflowId", WORKFLOW_ID, "node", "sqlAgent"));
        assertThat(unknown.path("success").asBoolean()).isFalse();
        assertThat(unknown.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(unknown.path("error").path("message").asText()).contains("orchestrator");
    }

    @Test
    void theFirstCallListsEveryNode_andAContinuationDoesNot() throws Exception {
        JsonNode first = call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "new"))).path("data");
        assertThat(first.path("index")).hasSize(3);
        assertThat(first.path("index").get(1).path("llmCalls").get(0).path("id").asText()).isEqualTo("g2");

        JsonNode resumed = call(Map.of("workflowId", WORKFLOW_ID,
                "resume", Map.of("llmCallId", "g2", "item", "output"))).path("data");
        assertThat(resumed.has("index")).isFalse();
        assertThat(resumed.has("profile")).isFalse();
    }

    @Test
    void anOldTextRecordIsMarkedLegacy() throws Exception {
        given(workflowTraceReader.viewOf("g1")).willReturn(new GenerationView(GenerationView.LEGACY,
                new GenerationInput("SYS", List.of(msg("user", "질문")), List.of(), null, null),
                "{\"finishReason\":\"stop\"}", "========== MESSAGES ==========\n[USER]\n질문"));

        JsonNode gens = generations(call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "new"))));

        assertThat(gens.get(0).path("format").asText()).isEqualTo("legacy");
        assertThat(gens.get(1).path("format").asText()).isEqualTo("structured");
    }

    @Test
    void badArgumentsAreRejectedWithTheirRule_neverAdjusted() throws Exception {
        assertInvalid(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "latest")), "messages");
        assertInvalid(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("include", List.of("tools"))), "include");
        assertInvalid(Map.of("workflowId", WORKFLOW_ID, "resume", Map.of("llmCallId", "g1", "item", "prompt")),
                "resume");
        assertInvalid(Map.of("workflowId", WORKFLOW_ID, "resume", Map.of("llmCallId", "nope", "item", "output")),
                "not among");
        // messages=new 에서 g3 는 messages[3] 부터다 — [1] 은 이 읽기에 없다
        assertInvalid(Map.of("workflowId", WORKFLOW_ID,
                "resume", Map.of("llmCallId", "g3", "item", "messages[1]")), "does not include");
        // output 도 끊겨 이어 읽힐 수 있다 — 그 글 길이를 넘는 offset 은 거절한다
        assertInvalid(Map.of("workflowId", WORKFLOW_ID,
                "resume", Map.of("llmCallId", "g3", "item", "output", "offset", 100_000)), "offset");
    }

    private void assertInvalid(Map<String, Object> args, String mentions) throws Exception {
        JsonNode r = call(args);
        assertThat(r.path("success").asBoolean()).as(args.toString()).isFalse();
        assertThat(r.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(r.path("error").path("message").asText()).contains(mentions);
    }

    // ── 준비물 ──

    private static JsonNode generations(JsonNode response) {
        List<JsonNode> out = new ArrayList<>();
        response.path("data").path("llmCalls").forEach(out::add);
        return JsonMappers.DEFAULT.valueToTree(out);
    }

    private static Map<String, Object> msg(String role, String content) {
        return Map.of("role", role, "content", content);
    }

    private static GenerationView view(String system, List<String> toolNames, List<Map<String, Object>> messages,
            String output) {
        List<Map<String, Object>> tools = toolNames.stream()
                .map(n -> Map.<String, Object>of("name", n, "description", n + " 설명")).toList();
        return new GenerationView(GenerationView.STRUCTURED,
                new GenerationInput(system, messages, tools, null, null), output, null);
    }

    private static Node node(String id, String name, int minute, String generationId) {
        return Node.builder().nodeId(id).nodeName(name).nodeStart(T0.plusMinutes(minute))
                .nodeStatus(Node.NodeStatus.completed)
                .generations(List.of(Generation.builder().id(generationId).model("m")
                        .generationStart(T0.plusMinutes(minute)).build()))
                .build();
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("getWorkflowTrace", handler.execute(state, "getWorkflowTrace", args)));
    }
}
