package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.config.security.QuviRole;
import com.daquv.quvi.config.security.QuviUserDetails;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.dto.suggestion.SuggestionBatchDto;
import com.daquv.quvi.dto.suggestion.SuggestionCountsDto;
import com.daquv.quvi.dto.suggestion.SuggestionItemDto;
import com.daquv.quvi.entity.SignalKind;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.suggestion.SuggestionReviewService;
import com.daquv.quvi.service.user.UserNameService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — ListSuggestions reads what the Suggestions screen reads (the queue under its filters and sort, the Batch
 * heads, the counts, one Suggestion whatever its status) in the Universe the person stands in, never one an argument names, for
 * the queue's readers only; a value the service would silently read as "no filter" is rejected, and a view takes only its own
 * fields.
 *
 * Rule: SG-C2
 */
class ListSuggestionsViewsTest {

    private static final Long UNIVERSE = 7L;
    private static final LocalDateTime AT = LocalDateTime.of(2026, 12, 16, 9, 0);

    private final SuggestionReviewService review = mock(SuggestionReviewService.class);
    private final SettingService settings = mock(SettingService.class);
    private final UserNameService names = mock(UserNameService.class);
    private final ListSuggestionsHandler handler = new ListSuggestionsHandler(review, settings, names);
    private AgentState state;

    @BeforeEach
    void setUp() {
        state = new AgentState();
        state.setUserId("op");
        when(settings.universeIdOf("op")).thenReturn(UNIVERSE);
        authenticate(Set.of(QuviRole.AUDITOR));
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    private static SuggestionItemDto item(String id, Suggestion.Status status) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("question", "sales by region");
        return new SuggestionItemDto(id, "wf-1", Suggestion.Source.MCP, Suggestion.Kind.EVAL_CASE, Suggestion.Action.ADD,
                "user2", "SuggestAddEvalCase", arguments, "sales by region", "asked twice", "by region please",
                List.of(new Suggestion.Line(Suggestion.Label.QUESTION, "sales by region")), status, null, null, null,
                null, 2, 1, List.of(new SuggestionItemDto.SignalCount(SignalKind.SAVED_SQL, 3)), "mcp-s1", 2, AT);
    }

    @Test
    void theQueueIsReadUnderTheScreensFiltersAndSort_inThePersonsUniverse() throws Exception {
        SuggestionItemDto row = item("wf-1:MCP:0", Suggestion.Status.PENDING);
        when(review.window(eq(UNIVERSE), argThat(f -> f.status() == Suggestion.Status.PENDING
                        && f.kind() == Suggestion.Kind.EVAL_CASE && f.source() == Suggestion.Source.MCP
                        && "region".equals(f.query())),
                argThat(g -> "mcp-s1".equals(g.batch()) && !g.looseOnly()), eq(SuggestionReviewService.Sort.RECENT),
                eq(20), eq(10))).thenReturn(new SuggestionReviewService.Window(List.of(row), 41));

        JsonNode r = call("kind", "eval_case", "source", "MCP", "q", "region", "batch", "mcp-s1", "sort", "recent",
                "limit", 10, "offset", 20, "universeId", 99);

        JsonNode data = r.path("data");
        assertThat(data.path("items").get(0).path("id").asText()).isEqualTo("wf-1:MCP:0");
        assertThat(data.path("total").asInt()).isEqualTo(41);
        assertThat(data.path("shownCount").asInt()).isEqualTo(1);
        assertThat(data.path("truncated").asBoolean()).isTrue();
    }

    @Test
    void batchHeadsCarryTheLooseCountAndTheNamesOfTheirPeople() throws Exception {
        SuggestionBatchDto head = new SuggestionBatchDto("mcp-s1", "user2", 3, Map.of("ADD", 2, "DELETE", 1), 2, AT, AT);
        when(review.batchWindow(eq(UNIVERSE), argThat(f -> f.action() == Suggestion.Action.ADD), eq(0), eq(10)))
                .thenReturn(new SuggestionReviewService.BatchWindow(List.of(head), 1, 4));
        when(names.namesOf(List.of("user2"))).thenReturn(Map.of("user2", "Kim"));

        JsonNode r = call("view", "batches", "action", "ADD");

        JsonNode data = r.path("data");
        assertThat(data.path("batches").get(0).path("id").asText()).isEqualTo("mcp-s1");
        assertThat(data.path("looseTotal").asInt()).isEqualTo(4);
        assertThat(data.path("names").path("user2").asText()).isEqualTo("Kim");
        assertThat(data.path("truncated").asBoolean()).isFalse();
    }

    @Test
    void theCountsLeaveOutTheirOwnFilter_andOneSuggestionIsReadWhateverItsStatus() throws Exception {
        SuggestionCountsDto counts = new SuggestionCountsDto(Map.of("EVAL_CASE:ADD", 3),
                Map.of("PENDING", 3, "APPLIED", 1), Map.of("MCP", 3));
        when(review.counts(eq(UNIVERSE), argThat(f -> f.status() == Suggestion.Status.DISMISSED),
                argThat(g -> g.looseOnly()))).thenReturn(counts);
        when(review.item(UNIVERSE, "wf-2:MCP:1")).thenReturn(item("wf-2:MCP:1", Suggestion.Status.DISMISSED));

        JsonNode counted = call("view", "counts", "status", "DISMISSED", "loose", true);
        JsonNode one = call("view", "one", "id", " wf-2:MCP:1 ");

        assertThat(counted.path("data").path("byStatus").path("PENDING").asInt()).isEqualTo(3);
        assertThat(counted.path("data").path("cells").path("EVAL_CASE:ADD").asInt()).isEqualTo(3);
        assertThat(one.path("data").path("items").get(0).path("status").asText()).isEqualTo("DISMISSED");
        assertThat(one.path("data").path("total").asInt()).isEqualTo(1);
    }

    @Test
    void aValueTheServiceWouldReadAsNoFilterIsRejected_andAViewTakesOnlyItsOwnFields() throws Exception {
        for (Map<String, Object> bad : List.<Map<String, Object>>of(Map.of("status", "DONE"), Map.of("kind", "TABLE"),
                Map.of("sort", "OLDEST"), Map.of("view", "queue"))) {
            assertThat(call(bad).path("error").path("code").asText()).as(bad.toString()).isEqualTo("INVALID_ARGUMENT");
        }
        JsonNode sortOnCounts = call("view", "counts", "sort", "RECENT");
        JsonNode idOnList = call("id", "wf-1:MCP:0");
        JsonNode noId = call("view", "one");

        assertThat(sortOnCounts.path("error").path("message").asText()).contains("sort");
        assertThat(idOnList.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(noId.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        verify(review, never()).window(any(), any(), any(), any(), anyInt(), anyInt());
        verify(review, never()).item(any(), any());
    }

    @Test
    void aRoleOutsideTheQueuesReadersReadsNothing() throws Exception {
        authenticate(Set.of(QuviRole.ACCESS_ADMIN));

        for (String view : List.of("list", "batches", "counts")) {
            assertThat(call("view", view).path("error").path("code").asText()).as(view).isEqualTo("NOT_AUTHORIZED");
        }
        verifyNoInteractions(review);
    }

    @Test
    void noUniverseForThePersonIsOneAnswer() throws Exception {
        when(settings.universeIdOf("op")).thenReturn(null);

        assertThat(call().path("error").path("code").asText()).isEqualTo("NOT_CONFIGURED");
        verifyNoInteractions(review);
    }

    private JsonNode call(Object... kv) throws Exception {
        Map<String, Object> args = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            args.put((String) kv[i], kv[i + 1]);
        }
        return call(args);
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        return JsonMappers.DATE_AS_STRING.readTree(whenSuccess("ListSuggestions",
                handler.execute(state, "ListSuggestions", args)));
    }

    private static void authenticate(Set<QuviRole> roles) {
        User user = User.builder().userId("op").build();
        QuviUserDetails details = new QuviUserDetails(user, roles);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(details, null, details.getAuthorities()));
    }
}
