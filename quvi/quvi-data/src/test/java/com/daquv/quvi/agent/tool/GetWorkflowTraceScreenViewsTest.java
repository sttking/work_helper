package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.chat.controller.ChatVocController;
import com.daquv.quvi.chat.dto.ChatVocDto;
import com.daquv.quvi.chat.entity.ChatVocStatus;
import com.daquv.quvi.controller.TraceController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.trace.TraceGenerationDto;
import com.daquv.quvi.dto.trace.TraceReportDto;
import com.daquv.quvi.dto.trace.TraceResultDto;
import com.daquv.quvi.dto.trace.WorkflowFailure;
import com.daquv.quvi.dto.trace.WorkflowTraceDto;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.agent.NodeEffort;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.service.trace.TraceReading;
import com.daquv.quvi.service.workflow.WorkflowTraceReader;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the Trace screen's Workflow detail (timeline, what the person got and the report, one Node's state,
 * one record, one LLM call's text, the VOCs) is read through GetWorkflowTrace as what the screen's own request answers for
 * the same person: the same controller call, the same JSON as the body, a Workflow with no result or report answering null
 * fields and a Node with no state answering a null text, a refusal passed on as the refusal it is; a view takes only the
 * arguments named for it, llmCall reads exactly one call, and the VOCs are refused where the browser channel is off.
 *
 * Rule: TR-C8, TR-I7
 */
class GetWorkflowTraceScreenViewsTest {

    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 16, 9, 0);

    private final TraceController trace = mock(TraceController.class);
    private final ChatVocController vocs = mock(ChatVocController.class);
    private GetWorkflowTraceHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new GetWorkflowTraceHandler(mock(WorkflowTraceReader.class), mock(TraceReadService.class),
                new ReadBudget(1024, TokenEstimator.fixed(1)), new WorkflowTraceViews(trace, vocs));
        state = new AgentState();
        state.setUserId("operator");
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        Map<String, Object> all = new HashMap<>(args);
        all.putIfAbsent("workflowId", "wf-1");
        return JsonMappers.DEFAULT.readTree(whenSuccess("GetWorkflowTrace",
                handler.execute(state, "GetWorkflowTrace", all)));
    }

    // 화면이 받는 JSON 과 같은 글 — 숫자의 노드 종류(int·long)가 갈리지 않게 글로 내려 다시 읽는다.
    private static JsonNode screen(Object data) throws Exception {
        return JsonMappers.DEFAULT.readTree(JsonMappers.DATE_AS_STRING.writeValueAsString(data));
    }

    private static WorkflowTraceDto workflow() {
        WorkflowTraceDto.GenerationDto generation = new WorkflowTraceDto.GenerationDto("g-1", "model-a",
                "{\"input\":10}", AT, AT.plusSeconds(2), true, true, null);
        WorkflowTraceDto.NodeDto node = new WorkflowTraceDto.NodeDto("n-1", "SCHEMA_LINKING", "done", AT,
                AT.plusSeconds(3), true, false, List.of(generation));
        TraceReading reading = new TraceReading(Set.of("g-0"),
                List.of(new TraceReading.AttemptReading(1, "n-1", 0)), new TraceReading.FailurePoint("n-1", 1),
                Map.of("wf-child", "n-1"), 0);
        return new WorkflowTraceDto("wf-1", "sales by region", AT, AT.plusSeconds(40), "error", "NL2SQL",
                "{\"steps\":[]}", "[{\"sql\":\"SELECT 1\"}]", List.of(node), reading,
                new WorkflowFailure(WorkflowFailure.SQL_EXECUTION, "column not found", "e-1"),
                new WorkflowTraceDto.ParentDto("wf-0"),
                List.of(new WorkflowTraceDto.ChildDto("wf-child", "sales of last month", "done", AT, AT)),
                new WorkflowTraceDto.SubjectDto("wf-0", "REWRITE"),
                List.of(new WorkflowTraceDto.SupportCallDto("wf-s", "REWRITE", "REWRITE", "done", AT, AT, "{}")),
                "balanced", "10.0.0.1", "web", Map.of("LABEL", "off"),
                List.of(new WorkflowTraceDto.RecordDto("assembly", "ASSEMBLY", AT)),
                List.of(new NodeEffort("SCHEMA_LINKING", "low", true)));
    }

    @Test
    void timeline_isTheDetailScreensRead() throws Exception {
        when(trace.workflowTrace("wf-1")).thenReturn(ok(workflow()));

        JsonNode response = call(Map.of("view", "timeline"));

        assertThat(response.path("data").path("view").asText()).isEqualTo("timeline");
        assertThat(response.path("data").path("body")).isEqualTo(screen(workflow()));
    }

    @Test
    void result_isWhatThePersonGotAndTheReport_nullWhenTheTurnHasNone() throws Exception {
        TraceResultDto result = new TraceResultDto("Sales were 10.", List.of(new TraceResultDto.Item(0, "SELECT 1",
                false, null, new TraceResultDto.Error("E1", "failed"), 2,
                List.of(new TraceResultDto.Column("amount", null)), List.of(List.of("10"), Arrays.asList((String) null)))));
        TraceReportDto report = TraceReportDto.of(31L, "Monthly sales", AT, AT.plusDays(1), true);
        when(trace.workflowResult("wf-1")).thenReturn(ok(result));
        when(trace.workflowReport("wf-1")).thenReturn(ok(report));
        when(trace.workflowResult("wf-2")).thenReturn(ok(null));
        when(trace.workflowReport("wf-2")).thenReturn(ok(null));

        JsonNode body = call(Map.of("view", "result")).path("data").path("body");
        assertThat(body.path("result")).isEqualTo(screen(result));
        assertThat(body.path("report")).isEqualTo(screen(report));
        assertThat(body.path("result").path("sqls").get(0).path("rows").get(1).get(0).isNull())
                .as("a database NULL stays null").isTrue();

        JsonNode none = call(Map.of("view", "result", "workflowId", "wf-2")).path("data").path("body");
        assertThat(none.path("result").isNull()).isTrue();
        assertThat(none.path("report").isNull()).isTrue();
    }

    @Test
    void aNodeStateOrARecord_isTheScreensTextInOneField_nullWhenNoneWasKept() throws Exception {
        when(trace.nodeState("wf-1", "n-1")).thenReturn(ok("{\"tables\":[\"orders\"]}"));
        when(trace.nodeState("wf-1", "n-2")).thenReturn(ok(null));
        when(trace.record("wf-1", "assembly")).thenReturn(ok("assembled"));

        assertThat(call(Map.of("view", "state", "nodeId", "n-1")).path("data").path("body").path("state").asText())
                .isEqualTo("{\"tables\":[\"orders\"]}");
        assertThat(call(Map.of("view", "state", "nodeId", "n-2")).path("data").path("body").path("state").isNull())
                .isTrue();
        assertThat(call(Map.of("view", "record", "field", "assembly")).path("data").path("body").path("record").asText())
                .isEqualTo("assembled");
    }

    @Test
    void llmCall_isOneCallsTextOrItsFields() throws Exception {
        TraceGenerationDto whole = new TraceGenerationDto("structured", "the prompt", null, "out", null);
        TraceGenerationDto fields = new TraceGenerationDto("structured", null, "{\"a\":1}", "out", null);
        when(trace.generationTexts("wf-1", "g-1", "")).thenReturn(ok(whole));
        when(trace.generationTexts("wf-1", "g-1", "fields")).thenReturn(ok(fields));

        assertThat(call(Map.of("view", "llmCall", "llmCalls", List.of("g-1"))).path("data").path("body"))
                .isEqualTo(screen(whole));
        assertThat(call(Map.of("view", "llmCall", "llmCalls", List.of("g-1"), "byField", true)).path("data").path("body"))
                .isEqualTo(screen(fields));

        JsonNode two = call(Map.of("view", "llmCall", "llmCalls", List.of("g-1", "g-2")));
        assertThat(two.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        JsonNode none = call(Map.of("view", "llmCall"));
        assertThat(none.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void vocs_areTheVocsFiledOnTheWorkflow_andRefusedWhereTheBrowserChannelIsOff() throws Exception {
        ChatVocDto voc = new ChatVocDto(5L, "user1", 7L, "Sales", "sales by region", "wf-1", "s-1", "wrong total",
                null, AT, null, ChatVocStatus.WAITING_OPERATOR, false, false, null, 12L, false);
        when(vocs.byWorkflow("wf-1")).thenReturn(ok(List.of(voc)));

        assertThat(call(Map.of("view", "vocs")).path("data").path("body")).isEqualTo(screen(List.of(voc)));

        GetWorkflowTraceHandler withoutChat = new GetWorkflowTraceHandler(mock(WorkflowTraceReader.class),
                mock(TraceReadService.class), new ReadBudget(1024, TokenEstimator.fixed(1)),
                new WorkflowTraceViews(trace, null));
        JsonNode refused = JsonMappers.DEFAULT.readTree(withoutChat.execute(state, "GetWorkflowTrace",
                new HashMap<>(Map.of("workflowId", "wf-1", "view", "vocs"))));
        assertThat(refused.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
    }

    @Test
    void aWorkflowOutsideThePersonsScopeOrUnknown_isTheRefusalTheScreenGets() throws Exception {
        when(trace.workflowTrace("wf-out")).thenThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED));
        when(trace.workflowTrace("wf-none")).thenThrow(new BusinessException(ExceptionMessage.NOT_FOUND));

        assertThat(call(Map.of("view", "timeline", "workflowId", "wf-out")).path("error").path("code").asText())
                .isEqualTo("NOT_AUTHORIZED");
        assertThat(call(Map.of("view", "timeline", "workflowId", "wf-none")).path("error").path("code").asText())
                .isEqualTo("INVALID_ARGUMENT");
    }

    @Test
    void aViewTakesOnlyTheArgumentsNamedForIt_andARequiredOneIsAsked() throws Exception {
        for (Map<String, Object> bad : List.of(
                Map.<String, Object>of("view", "timeline", "node", "orchestrator"),
                Map.<String, Object>of("view", "result", "nodeId", "n-1"),
                Map.<String, Object>of("view", "state", "nodeId", "n-1", "field", "assembly"),
                Map.<String, Object>of("view", "vocs", "offset", 3),
                Map.<String, Object>of("view", "llmCall", "llmCalls", List.of("g-1"), "prompt", Map.of("messages", "all")))) {
            JsonNode response = call(bad);
            assertThat(response.path("success").asBoolean()).as(bad.toString()).isFalse();
            assertThat(response.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        }
        assertThat(call(Map.of("view", "state")).path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(call(Map.of("view", "record")).path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(call(Map.of("view", "trace", "nodeId", "n-1")).path("error").path("code").asText())
                .isEqualTo("INVALID_ARGUMENT");
        assertThat(call(Map.of("view", "screen")).path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verifyNoInteractions(trace);
    }
}
