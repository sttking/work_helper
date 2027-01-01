package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.chat.controller.ChatMessageController;
import com.daquv.quvi.chat.controller.ChatVocController;
import com.daquv.quvi.chat.dto.ChatMessageDto;
import com.daquv.quvi.controller.TraceController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.trace.TraceFilter;
import com.daquv.quvi.dto.trace.TracePage;
import com.daquv.quvi.dto.trace.TraceSessionDetailDto;
import com.daquv.quvi.dto.trace.TraceSessionDto;
import com.daquv.quvi.dto.trace.TraceSummaryDto;
import com.daquv.quvi.dto.trace.TraceWorkflowDto;
import com.daquv.quvi.dto.trace.WorkflowFailure;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.trace.TraceReadService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the Trace screen's Session list, Session detail, conversation record and window counts are read
 * through ListWorkflows as what the screen's own request answers for the same person: the same controller call with the
 * screen's defaults, the same JSON as the body, a refusal passed on as the refusal it is; a view takes only the arguments
 * named for it; the Workflow list carries what the screen's rows draw (failure, a VOC mark, the sort applied, a whole
 * question when asked for) inside a 90-day window, and a window cut off says so.
 *
 * Rule: TR-C7, TR-I22
 */
class ListWorkflowsTraceViewsTest {

    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 17, 12, 0);
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 16, 9, 0);

    private final TraceController trace = mock(TraceController.class);
    private final ChatMessageController messages = mock(ChatMessageController.class);
    private final ChatVocController vocs = mock(ChatVocController.class);
    private final TraceReadService traceReadService = mock(TraceReadService.class);
    private ListWorkflowsHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new ListWorkflowsHandler(traceReadService, null, new WorkflowSessionViews(trace, messages, vocs),
                Clock.fixed(NOW.toInstant(ZoneOffset.UTC), ZoneOffset.UTC));
        state = new AgentState();
        state.setUserId("operator");
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    private static TraceSessionDto session() {
        return new TraceSessionDto("s-1", "user1", 7L, "Sales", AT, AT.plusMinutes(3), "sales by region", "closed",
                null, null);
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("ListWorkflows",
                handler.execute(state, "ListWorkflows", new HashMap<>(args))));
    }

    // 화면이 받는 JSON 과 같은 글 — 숫자의 노드 종류(int·long)가 갈리지 않게 글로 내려 다시 읽는다.
    private static JsonNode screen(Object data) throws Exception {
        return JsonMappers.DEFAULT.readTree(JsonMappers.DATE_AS_STRING.writeValueAsString(data));
    }

    @Test
    void sessions_areTheScreensListRead_withItsDefaults() throws Exception {
        TracePage<TraceSessionDto> page = TracePage.of(List.of(session()), 0, 20, 1, "time,desc");
        when(trace.listSessions(null, null, null, null, null, null, 0, 20)).thenReturn(ok(page));

        JsonNode response = call(Map.of("view", "sessions"));

        assertThat(response.path("data").path("view").asText()).isEqualTo("sessions");
        assertThat(response.path("data").path("body")).isEqualTo(screen(page));
    }

    @Test
    void sessions_carryTheFiltersTheScreenSends_andOnlyNarrowWhatThePersonMayRead() throws Exception {
        TracePage<TraceSessionDto> page = TracePage.of(List.of(), 1, 50, 0, "user,asc");
        when(trace.listSessions("kim", "sales", AT, AT.plusDays(1).withHour(23).withMinute(59).withSecond(59), "closed",
                "user,asc", 1, 50)).thenReturn(ok(page));

        JsonNode response = call(Map.of("view", "sessions", "userId", "kim", "question", "sales",
                "startFrom", "2026-12-16T09:00:00", "startTo", "2026-12-17", "status", "closed", "sort", "user,asc",
                "page", 1, "limit", 50));

        assertThat(response.path("data").path("body")).isEqualTo(screen(page));

        TracePage<TraceSessionDto> capped = TracePage.of(List.of(), 0, 100, 0, "time,desc");
        when(trace.listSessions(null, null, null, null, null, null, 0, 100)).thenReturn(ok(capped));
        assertThat(call(Map.of("view", "sessions", "limit", 5000)).path("data").path("body").path("size").asInt())
                .as("an oversized page is capped, not refused").isEqualTo(100);
    }

    @Test
    void aSession_comesWithItsWorkflows_andWhichOfThemHaveAVoc() throws Exception {
        TraceWorkflowDto turn = new TraceWorkflowDto("wf-1", "NL2SQL", "user1", AT, AT.plusSeconds(40), "error",
                "sales by region", List.of("retry:1"), new WorkflowFailure(WorkflowFailure.SQL_EXECUTION, "no column", "e-1"),
                null, List.of());
        TraceSessionDetailDto detail = new TraceSessionDetailDto(session(), List.of(turn));
        when(trace.sessionDetail("s-1")).thenReturn(ok(detail));
        when(vocs.workflowIdsWithVocInSession("s-1")).thenReturn(ok(List.of("wf-1")));

        JsonNode body = call(Map.of("view", "session", "sessionId", "s-1")).path("data").path("body");

        assertThat(body.path("session")).isEqualTo(screen(detail.session()));
        assertThat(body.path("workflows")).isEqualTo(screen(detail.workflows()));
        assertThat(body.path("vocWorkflowIds")).isEqualTo(screen(List.of("wf-1")));
    }

    @Test
    void aSessionOutsideThePersonsScope_isTheRefusalTheScreenGets() throws Exception {
        when(trace.sessionDetail("s-2")).thenThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED));

        JsonNode response = call(Map.of("view", "session", "sessionId", "s-2"));

        assertThat(response.path("success").asBoolean()).isFalse();
        assertThat(response.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
    }

    @Test
    void theVocMarkIsLeftOut_notAnsweredNone_whereItCannotBeRead() throws Exception {
        when(trace.sessionDetail("s-1")).thenReturn(ok(new TraceSessionDetailDto(session(), List.of())));
        when(vocs.workflowIdsWithVocInSession("s-1")).thenThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED));

        JsonNode body = call(Map.of("view", "session", "sessionId", "s-1")).path("data").path("body");
        assertThat(body.has("vocWorkflowIds")).isFalse();

        ListWorkflowsHandler withoutChat = new ListWorkflowsHandler(traceReadService, null,
                new WorkflowSessionViews(trace, null, null), Clock.systemDefaultZone());
        JsonNode off = JsonMappers.DEFAULT.readTree(whenSuccess("ListWorkflows",
                withoutChat.execute(state, "ListWorkflows", new HashMap<>(Map.of("view", "session", "sessionId", "s-1")))));
        assertThat(off.path("data").path("body").has("vocWorkflowIds")).isFalse();
        assertThat(off.path("data").path("body").path("session").path("sessionId").asText()).isEqualTo("s-1");
    }

    @Test
    void messages_areTheConversationRecord_retractedOnesIncluded_andRefusedWhereTheBrowserChannelIsOff()
            throws Exception {
        List<ChatMessageDto> record = List.of(new ChatMessageDto(1L, "user", AT, "sales by region", null),
                new ChatMessageDto(2L, "AGENT", AT.plusSeconds(5), "{\"content\":[]}", AT.plusMinutes(1).toString()));
        when(messages.all("s-1")).thenReturn(ok(record));

        JsonNode response = call(Map.of("view", "messages", "sessionId", "s-1"));

        assertThat(response.path("data").path("body")).isEqualTo(screen(record));
        assertThat(response.path("data").path("body").get(1).path("retractedAt").asText()).isNotEmpty();

        ListWorkflowsHandler withoutChat = new ListWorkflowsHandler(traceReadService, null,
                new WorkflowSessionViews(trace, null, null), Clock.systemDefaultZone());
        JsonNode refused = JsonMappers.DEFAULT.readTree(
                withoutChat.execute(state, "ListWorkflows", new HashMap<>(Map.of("view", "messages", "sessionId", "s-1"))));
        assertThat(refused.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
    }

    @Test
    void summary_countsTheWindowTheScreenAsks_andNarrowsNoList() throws Exception {
        TraceSummaryDto summary = new TraceSummaryDto("1h", AT, 120, 3, 5);
        when(trace.summary("1h")).thenReturn(ok(summary));
        when(trace.summary(null)).thenReturn(ok(new TraceSummaryDto("10m", AT, 1, 0, 0)));

        assertThat(call(Map.of("view", "summary", "since", "1h")).path("data").path("body")).isEqualTo(screen(summary));
        assertThat(call(Map.of("view", "summary")).path("data").path("body").path("since").asText()).isEqualTo("10m");
    }

    @Test
    void aViewTakesOnlyTheArgumentsNamedForIt_andARequiredOneIsAsked() throws Exception {
        for (Map<String, Object> bad : List.of(
                Map.<String, Object>of("view", "sessions", "sessionId", "s-1"),
                Map.<String, Object>of("view", "session", "sessionId", "s-1", "userId", "kim"),
                Map.<String, Object>of("view", "summary", "limit", 5),
                Map.<String, Object>of("view", "messages", "sessionId", "s-1", "since", "1h"))) {
            JsonNode response = call(bad);
            assertThat(response.path("success").asBoolean()).as(bad.toString()).isFalse();
            assertThat(response.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        }
        JsonNode missing = call(Map.of("view", "session"));
        assertThat(missing.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        JsonNode unreadableTime = call(Map.of("view", "sessions", "startFrom", "yesterday"));
        assertThat(unreadableTime.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verifyNoInteractions(messages);
    }

    @Test
    void aLongBodyIsCutAtTheWindow_andReadsOnFromNextOffset() throws Exception {
        List<ChatMessageDto> many = new ArrayList<>();
        for (int i = 0; i < 300; i++) {
            many.add(new ChatMessageDto((long) i, "user", AT, "message " + "x".repeat(100), null));
        }
        when(messages.all("s-1")).thenReturn(ok(many));

        StringBuilder text = new StringBuilder();
        Integer offset = null;
        int calls = 0;
        do {
            Map<String, Object> args = new HashMap<>(Map.of("view", "messages", "sessionId", "s-1"));
            if (offset != null) {
                args.put("offset", offset);
            }
            JsonNode data = call(args).path("data");
            assertThat(data.path("bodyText").asText().length()).isLessThanOrEqualTo(12_000);
            text.append(data.path("bodyText").asText());
            offset = data.path("nextOffset").isNull() ? null : data.path("nextOffset").asInt();
            calls++;
        } while (offset != null);

        assertThat(calls).isGreaterThan(1);
        assertThat(JsonMappers.DEFAULT.readTree(text.toString())).isEqualTo(screen(many));
    }

    @Test
    void workflowRows_carryWhatTheScreenDraws_failure_theVocMark_andTheSortApplied() throws Exception {
        TraceWorkflowDto failed = new TraceWorkflowDto("wf-1", "NL2SQL", "user1", AT, AT.plusSeconds(40), "error",
                "sales by region", List.of(), new WorkflowFailure(WorkflowFailure.SQL_EXECUTION, "no column", "e-1"),
                null, List.of());
        TraceWorkflowDto fine = new TraceWorkflowDto("wf-2", "NL2SQL", "user1", AT, AT.plusSeconds(4), "completed",
                "q", List.of(), null, null, List.of());
        when(traceReadService.listWorkflowsForAgent(anyString(), any(), any(), anyInt(), anyInt()))
                .thenReturn(TracePage.of(List.of(failed, fine), 0, 20, 2, "user,asc"));
        when(vocs.workflowIdsWithVoc(any())).thenReturn(ok(List.of("wf-1")));

        JsonNode data = call(Map.of("sort", "user,asc", "channel", "CHAT", "group", "g-1", "exactUser", true,
                "userId", "user1")).path("data");

        assertThat(data.path("sort").asText()).isEqualTo("user,asc");
        JsonNode first = data.path("workflows").get(0);
        assertThat(first.path("failure").path("category").asText()).isEqualTo(WorkflowFailure.SQL_EXECUTION);
        assertThat(first.path("failure").path("message").asText()).isEqualTo("no column");
        assertThat(first.path("hasVoc").asBoolean()).isTrue();
        JsonNode second = data.path("workflows").get(1);
        assertThat(second.has("failure")).isFalse();
        assertThat(second.has("hasVoc")).isFalse();

        ArgumentCaptor<TraceFilter> filter = ArgumentCaptor.forClass(TraceFilter.class);
        Mockito.verify(traceReadService).listWorkflowsForAgent(anyString(), filter.capture(), Mockito.eq("user,asc"),
                Mockito.eq(0), Mockito.eq(20));
        assertThat(filter.getValue().exactUser()).isTrue();
        assertThat(filter.getValue().channel()).isEqualTo("CHAT");
        assertThat(filter.getValue().group()).isEqualTo("g-1");
    }

    @Test
    void exactUserNeedsAUserId_andAnUnknownChannelIsRefusedNotIgnored() throws Exception {
        assertThat(call(Map.of("exactUser", true)).path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        JsonNode channel = call(Map.of("channel", "PHONE"));
        assertThat(channel.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(channel.path("error").path("message").asText()).contains("QUESTIONS");
    }

    @Test
    void aQuestionIsReturnedWhole_asFarAsAskedFor() throws Exception {
        TraceWorkflowDto longQuestion = new TraceWorkflowDto("wf-1", "NL2SQL", "user1", AT, null, "completed",
                "q".repeat(1000), List.of());
        when(traceReadService.listWorkflowsForAgent(anyString(), any(), any(), anyInt(), anyInt()))
                .thenReturn(TracePage.of(List.of(longQuestion), 0, 20, 1, "time,desc"));

        JsonNode cut = call(Map.of()).path("data").path("workflows").get(0);
        assertThat(cut.path("question").asText()).hasSize(200);
        assertThat(cut.path("questionTruncated").asBoolean()).isTrue();

        JsonNode whole = call(Map.of("questionChars", 4000)).path("data").path("workflows").get(0);
        assertThat(whole.path("question").asText()).hasSize(1000);
        assertThat(whole.has("questionTruncated")).isFalse();
        assertThat(call(Map.of("questionChars", 99999)).path("data").path("workflows").get(0).path("question").asText())
                .hasSize(1000);
    }

    @Test
    void theWindowReachesNinetyDays_andOneBeyondIsCutAndSaid() throws Exception {
        when(traceReadService.listWorkflowsForAgent(anyString(), any(), any(), anyInt(), anyInt()))
                .thenReturn(TracePage.of(List.of(), 0, 20, 0, "time,desc"));

        JsonNode ninety = call(Map.of("startFrom", NOW.minusDays(90).toString())).path("data");
        assertThat(ninety.has("windowCut")).isFalse();
        assertThat(LocalDateTime.parse(ninety.path("startFrom").asText())).isEqualTo(NOW.minusDays(90));

        JsonNode longer = call(Map.of("startFrom", "2020-01-01T00:00:00")).path("data");
        assertThat(longer.has("windowCut")).isTrue();
        assertThat(LocalDateTime.parse(longer.path("startFrom").asText())).isEqualTo(NOW.minusDays(90));
    }
}
