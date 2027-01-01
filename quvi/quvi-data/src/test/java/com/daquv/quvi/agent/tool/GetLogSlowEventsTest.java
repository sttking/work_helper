package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.LogSourceProperties;
import com.daquv.quvi.service.workspace.TokenEstimator;
import com.daquv.quvi.service.log.LogSourceService;
import com.daquv.quvi.service.log.SlowEventReader;
import com.daquv.quvi.service.workspace.ReadBudget;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — the Slow Log screen's list is read through GetLog's view slowEvents as what the screen's own list
 * holds for one source: the same reader with the screen's default of 200 events, ERROR lines only on request, the events of
 * that source alone (its limit not spent on another source's lines) and how many lines every source holds now, as the body;
 * a source is named as for the lines view and an unregistered one is refused with the registered ones; the view takes no
 * command and the lines view takes none of the view's arguments; limits are checked, not clamped silently.
 *
 * Rule: OBS-C5
 */
class GetLogSlowEventsTest {

    private static final SlowEventReader.SlowEvent EVENT = new SlowEventReader.SlowEvent("quvi",
            "2026-12-16 09:00:00.000", "SLOW QUERY", 1200L, "main", "s-1/wf-1", "SLOW QUERY 1200ms", "raw line");
    private static final List<SlowEventReader.SourceState> SOURCES = List.of(
            new SlowEventReader.SourceState("quvi", LogSourceProperties.Transport.SELF, 40),
            new SlowEventReader.SourceState("web_quvi", LogSourceProperties.Transport.PUSH, 0));

    private final SlowEventReader reader = mock(SlowEventReader.class);
    private final LogSourceService logs = mock(LogSourceService.class);
    private GetLogHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new GetLogHandler(logs, new ReadBudget(4096, TokenEstimator.fixed(1)), reader);
        when(reader.sources()).thenReturn(SOURCES);
        state = new AgentState();
        state.setUserId("operator");
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess("GetLog", handler.execute(state, "GetLog", new HashMap<>(args))));
    }

    // 화면이 받는 JSON 과 같은 글 — 숫자의 노드 종류(int·long)가 갈리지 않게 글로 내려 다시 읽는다.
    private static JsonNode screen(Object data) throws Exception {
        return JsonMappers.DEFAULT.readTree(JsonMappers.DATE_AS_STRING.writeValueAsString(data));
    }

    @Test
    void slowEvents_areTheScreensListOfOneSource_withItsDefaultAndItsErrorKind() throws Exception {
        when(reader.recent(SlowEventReader.DEFAULT_LIMIT, "quvi")).thenReturn(List.of(EVENT));
        when(reader.recentErrors(50, "web_quvi")).thenReturn(List.of());

        JsonNode slow = call(Map.of("view", "slowEvents", "sourceName", "quvi"));
        assertThat(slow.path("data").path("view").asText()).isEqualTo("slowEvents");
        assertThat(slow.path("data").path("body")).isEqualTo(screen(Map.of("events", List.of(EVENT), "sources", SOURCES)));
        assertThat(slow.path("data").path("body").path("sources").get(1).path("lines").asInt())
                .as("every source's held lines come along, so an empty source reads as nothing to read").isZero();

        JsonNode errors = call(Map.of("view", "slowEvents", "sourceName", "web_quvi", "limit", 50, "kind", "ERROR"));
        assertThat(errors.path("data").path("body").path("events")).isEmpty();
    }

    @Test
    void aSourceNotRegisteredIsRefusedWithTheRegisteredOnes() throws Exception {
        JsonNode response = call(Map.of("view", "slowEvents", "sourceName", "nginx"));

        assertThat(response.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(response.path("error").path("message").asText()).contains("quvi", "web_quvi");
    }

    @Test
    void theViewsTakeOnlyTheirOwnArguments_andTheLimitIsCheckedNotClamped() throws Exception {
        for (Map<String, Object> bad : List.of(
                Map.<String, Object>of("view", "slowEvents", "sourceName", "quvi", "command", "grep SLOW"),
                Map.<String, Object>of("view", "slowEvents", "sourceName", "quvi", "limit", 0),
                Map.<String, Object>of("view", "slowEvents", "sourceName", "quvi", "limit", SlowEventReader.MAX_LIMIT + 1),
                Map.<String, Object>of("view", "slowEvents", "sourceName", "quvi", "kind", "WARN"),
                Map.<String, Object>of("sourceName", "quvi", "limit", 10),
                Map.<String, Object>of("sourceName", "quvi", "kind", "ERROR"),
                Map.<String, Object>of("view", "tail"))) {
            JsonNode response = call(bad);
            assertThat(response.path("success").asBoolean()).as(bad.toString()).isFalse();
            assertThat(response.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        }
        assertThat(call(Map.of("view", "slowEvents")).path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(call(Map.of("view", "lines")).path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        verifyNoInteractions(logs);
    }

    @Test
    void withoutTheReader_theViewIsNotAvailable() throws Exception {
        handler = new GetLogHandler(logs, new ReadBudget(4096, TokenEstimator.fixed(1)));

        assertThat(call(Map.of("view", "slowEvents", "sourceName", "quvi")).path("error").path("code").asText())
                .isEqualTo("TOOL_NOT_AVAILABLE");
    }
}
