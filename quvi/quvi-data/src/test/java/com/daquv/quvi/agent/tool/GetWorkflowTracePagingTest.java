package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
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
 * Purpose: invariant — 한 호출의 양은 모델 창의 몫이고, 넘는 부분은 {@code next} 를 {@code resume} 으로 돌려 끝까지 이어
 * 읽는다. 끝까지 따라가면 원문이 한 글자도 빠지거나 겹치지 않는다(예산을 넘는 항목 하나는 종류와 상관없이 그 안에서
 * 끊긴다 — tool 정의·output·tool call 이 대부분인 메시지는 JSON 글로).
 *
 * <p>이어 읽기가 한 글자라도 어긋나면 읽는 쪽은 에러 없이 틀린 trace 를 본다 — 그래서 합쳐서 원문과 견준다.
 *
 * Rule: TR-C8
 */
@ExtendWith(MockitoExtension.class)
class GetWorkflowTracePagingTest {

    private static final String WORKFLOW_ID = "wf-big";
    private static final LocalDateTime T0 = LocalDateTime.of(2026, 10, 28, 9, 0);

    @Mock private WorkflowTraceReader workflowTraceReader;
    @Mock private TraceReadService traceReadService;

    private AgentState state;
    private final Map<String, GenerationView> views = new HashMap<>();

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId("operator");
        given(traceReadService.authorizeWorkflowForAgent(anyString(), anyString()))
                .willReturn(Workflow.builder().workflowId(WORKFLOW_ID).userId("u1")
                        .workflowType(WorkflowType.NL2SQL).workflowStart(T0)
                        .workflowStatus(WorkflowStatus.completed).build());
    }

    @Test
    void followingNextToTheEnd_returnsEveryCharacterOnce_includingAMessageLargerThanTheBudget() throws Exception {
        String small = "가".repeat(300);
        String huge = "나".repeat(2_500);   // 예산(1,000자)보다 크다 — 안에서 끊긴다
        String tail = "다".repeat(300);
        stub(List.of(
                gen("n1", "g1", 0, "{\"finishReason\":\"tool_calls\"}", small, huge),
                gen("n2", "g2", 1, "{\"finishReason\":\"stop\"}", tail)));
        GenerationHandler h = new GenerationHandler(1_000);

        Map<String, StringBuilder> got = new LinkedHashMap<>();
        Object resume = null;
        int calls = 0;
        do {
            Map<String, Object> args = new HashMap<>(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "all")));
            if (resume != null) args.put("resume", resume);
            JsonNode data = h.call(args).path("data");
            collect(data, got);
            JsonNode next = data.path("next");
            resume = next.isNull() ? null : JsonMappers.DEFAULT.convertValue(next, Map.class);
            calls++;
            assertThat(calls).as("무한 루프 방지").isLessThan(30);
        } while (resume != null);

        assertThat(calls).isGreaterThan(2);
        assertThat(got.get("g1:messages[0]").toString()).isEqualTo(small);
        assertThat(got.get("g1:messages[1]").toString()).isEqualTo(huge);
        assertThat(got.get("g2:messages[0]").toString()).isEqualTo(tail);
    }

    @Test
    void aBigReadingWindowCarriesTheWholeRunInOneCall() throws Exception {
        stub(List.of(gen("n1", "g1", 0, "{\"finishReason\":\"stop\"}", "가".repeat(300), "나".repeat(300))));

        JsonNode data = new GenerationHandler(1_000_000).call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "all")))
                .path("data");

        assertThat(data.path("next").isNull()).isTrue();
        assertThat(data.path("llmCalls").get(0).path("prompt").path("messages").path("items")).hasSize(2);
    }

    @Test
    void aCutMessageSaysWhichCharactersCameBack() throws Exception {
        stub(List.of(gen("n1", "g1", 0, "{\"finishReason\":\"stop\"}", "나".repeat(2_500))));

        JsonNode data = new GenerationHandler(1_000).call(Map.of("workflowId", WORKFLOW_ID, "prompt", Map.of("messages", "all")))
                .path("data");

        JsonNode item = data.path("llmCalls").get(0).path("prompt").path("messages").path("items").get(0);
        assertThat(item.path("cut").path("from").asInt()).isZero();
        assertThat(item.path("cut").path("of").asInt()).isEqualTo(2_500);
        assertThat(item.path("cut").path("to").asInt()).isEqualTo(item.path("content").asText().length());
        assertThat(data.path("next").path("item").asText()).isEqualTo("messages[0]");
        assertThat(data.path("next").path("offset").asInt()).isEqualTo(item.path("cut").path("to").asInt());
    }

    @Test
    void toolDefinitionsOutputAndAToolCallMessageLargerThanTheBudget_areCutInsideAndReadToTheEnd() throws Exception {
        List<Map<String, Object>> tools = List.of(Map.of("name", "EditContext",
                "description", "d".repeat(2_500), "parameters", Map.of("type", "object")));
        Map<String, Object> editCall = Map.of("role", "assistant", "content", "",
                "toolCalls", List.of(Map.of("id", "c1", "name", "EditContext", "arguments", "x".repeat(3_000))));
        String output = "{\"finishReason\":\"stop\",\"content\":\"" + "o".repeat(2_500) + "\"}";
        stub(List.of(fixture("n1", "g1", 0, new GenerationInput(null, List.of(editCall), tools, null, null), output)));
        int budget = 1_000;
        GenerationHandler h = new GenerationHandler(budget);

        Map<String, StringBuilder> got = new LinkedHashMap<>();
        Object resume = null;
        int calls = 0;
        do {
            Map<String, Object> args = new HashMap<>(Map.of("workflowId", WORKFLOW_ID,
                    "prompt", Map.of("messages", "all", "include", List.of("toolDefinitions"))));
            if (resume != null) args.put("resume", resume);
            JsonNode response = h.call(args);
            assertThat(response.path("success").asBoolean()).as(response.toString()).isTrue();
            JsonNode data = response.path("data");
            for (JsonNode g : data.path("llmCalls")) {
                JsonNode t = g.path("prompt").path("tools");
                assertThat(t.has("definitions")).as("통째로 실리면 몫을 넘는다").isFalse();
                appendPiece(got, "tools", t, budget);
                for (JsonNode m : g.path("prompt").path("messages").path("items")) {
                    assertThat(m.has("toolCalls")).as("통째로 실리면 몫을 넘는다").isFalse();
                    appendPiece(got, "messages[" + m.path("index").asInt() + "]", m, budget);
                }
                appendPiece(got, "output", g.path("output"), budget);
            }
            JsonNode next = data.path("next");
            resume = next.isNull() ? null : JsonMappers.DEFAULT.convertValue(next, Map.class);
            calls++;
            assertThat(calls).as("무한 루프 방지").isLessThan(40);
        } while (resume != null);

        assertThat(calls).isGreaterThan(6);
        assertThat(JsonMappers.DEFAULT.readTree(got.get("tools").toString()))
                .isEqualTo(JsonMappers.DEFAULT.valueToTree(tools));
        assertThat(JsonMappers.DEFAULT.readTree(got.get("messages[0]").toString()))
                .isEqualTo(JsonMappers.DEFAULT.valueToTree(editCall));
        assertThat(got.get("output").toString()).isEqualTo(output);
    }

    // ── 준비물 ──

    /** 끊긴 항목의 조각({@code text} + {@code cut})을 이어 붙인다 — 조각은 자리가 맞물리고 하나가 몫을 넘지 않는다. */
    private static void appendPiece(Map<String, StringBuilder> got, String key, JsonNode item, int budget) {
        if (!item.has("cut")) {
            return;
        }
        StringBuilder sb = got.computeIfAbsent(key, k -> new StringBuilder());
        String part = item.path("text").asText();
        assertThat(item.path("cut").path("from").asInt()).as(key).isEqualTo(sb.length());
        assertThat(part.length()).as(key).isLessThanOrEqualTo(budget);
        sb.append(part);
        assertThat(item.path("cut").path("to").asInt()).as(key).isEqualTo(sb.length());
    }


    private void collect(JsonNode data, Map<String, StringBuilder> got) {
        for (JsonNode g : data.path("llmCalls")) {
            for (JsonNode m : g.path("prompt").path("messages").path("items")) {
                got.computeIfAbsent(g.path("id").asText() + ":messages[" + m.path("index").asInt() + "]",
                        k -> new StringBuilder()).append(m.path("content").asText());
            }
        }
    }

    /** nodes + views 를 reader mock 에 건다. */
    private void stub(List<Fixture> fixtures) {
        List<Node> nodes = new ArrayList<>();
        for (Fixture f : fixtures) {
            nodes.add(f.node());
            views.put(f.generationId(), f.view());
        }
        given(workflowTraceReader.nodesOf(WORKFLOW_ID)).willReturn(nodes);
        views.forEach((id, v) -> given(workflowTraceReader.viewOf(id)).willReturn(v));
    }

    private final class GenerationHandler {
        private final GetWorkflowTraceHandler handler;

        GenerationHandler(int budgetChars) {
            handler = new GetWorkflowTraceHandler(workflowTraceReader, traceReadService,
                    new ReadBudget(budgetChars, TokenEstimator.fixed(1)));
        }

        JsonNode call(Map<String, Object> args) throws Exception {
            return JsonMappers.DEFAULT.readTree(whenSuccess("getWorkflowTrace", handler.execute(state, "getWorkflowTrace", args)));
        }
    }

    private record Fixture(Node node, String generationId, GenerationView view) {}

    private static Fixture gen(String nodeId, String generationId, int minute, String output, String... messages) {
        List<Map<String, Object>> msgs = new ArrayList<>();
        for (String m : messages) msgs.add(Map.of("role", "user", "content", m));
        return fixture(nodeId, generationId, minute, new GenerationInput(null, msgs, List.of(), null, null), output);
    }

    private static Fixture fixture(String nodeId, String generationId, int minute, GenerationInput input,
            String output) {
        GenerationView view = new GenerationView(GenerationView.STRUCTURED, input, output, null);
        Node node = Node.builder().nodeId(nodeId).nodeName("loop - step" + minute)
                .nodeStart(T0.plusMinutes(minute)).nodeStatus(Node.NodeStatus.completed)
                .generations(List.of(Generation.builder().id(generationId).model("m")
                        .generationStart(T0.plusMinutes(minute)).build()))
                .build();
        return new Fixture(node, generationId, view);
    }
}
