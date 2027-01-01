package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.controller.CheckpointVersionController;
import com.daquv.quvi.controller.DbSourceController;
import com.daquv.quvi.controller.UniverseController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.dbsource.DbSourceResponseDto;
import com.daquv.quvi.dto.universe.UniverseDeletionSummary;
import com.daquv.quvi.dto.universe.UniverseNameDto;
import com.daquv.quvi.entity.User;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.repository.UserRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Entry;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.EntryView;
import com.daquv.quvi.service.checkpoint.CheckpointVersionService.Op;
import com.daquv.quvi.service.checkpoint.VersionItemKind;
import com.daquv.quvi.service.universe.UniverseScopeGuard;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — assembling, renaming, assigning, setting an Assignment Condition and dissolving a Universe from
 * the agent (the ops of EditUniverses) only raise a card, and the card carries its op so a press comes back to it: the agent's call writes nothing, a confirm it passes does not count as a press, and what the
 * Universes screen refuses is refused before a card goes up. Dissolution runs only with the name the person typed on the
 * card — the card the agent raises never carries one. An Assignment Condition is set back to an earlier Resources Version
 * through the same card, by entryId, and only an entry of that Universe's condition is taken.
 *
 * Rule: UX-I20, UNI-C14, MSF-C16, RV-C2
 */
class EditUniversesHandlerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String USER = "admin-1";

    private final UniverseController universes = mock(UniverseController.class);
    private final DbSourceController dbSources = mock(DbSourceController.class);
    private final UniverseScopeGuard scopeGuard = mock(UniverseScopeGuard.class);
    private final SettingService settings = mock(SettingService.class);
    private final UserRepository users = mock(UserRepository.class);
    private final CheckpointVersionController checkpoints = mock(CheckpointVersionController.class);
    private EditUniversesHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new EditUniversesHandler(universes, dbSources, scopeGuard, settings, users, checkpoints);
        state = new AgentState();
        state.setUserId(USER);
        state.setVersionId(7L);
        when(universes.listNames()).thenReturn(ok(List.of(new UniverseNameDto(1L, "Acme"),
                new UniverseNameDto(2L, "Sales"))));
        DbSourceResponseDto source = mock(DbSourceResponseDto.class);
        when(source.getId()).thenReturn(5L);
        when(source.getLabel()).thenReturn("warehouse");
        when(dbSources.getConnections(false)).thenReturn(ok(List.of(source)));
        when(universes.deletePreview(2L)).thenReturn(ok(summary(2L, "Sales", null)));
        when(universes.deletePreview(1L)).thenReturn(ok(summary(1L, "Acme", "user1 still stands in it")));
    }

    @Test
    void assemblingRaisesACardAndCreatesNothing() throws Exception {
        JsonNode res = call("assemble", Map.of("name", "Ops", "dbSourceIds", List.of(5), "confirm", true));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("changes").toString()).contains("Ops", "warehouse");
        verify(universes, never()).create(any());
    }

    @Test
    void anInactiveOrUnknownSourceGetsNoAssemblyCard() throws Exception {
        JsonNode res = call("assemble", Map.of("name", "Ops", "dbSourceIds", List.of(9)));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("9");
    }

    @Test
    void anOpIsRequiredAndAFieldItDoesNotTakeIsRefused() throws Exception {
        JsonNode none = MAPPER.readTree(whenSuccess("EditUniverses", handler.execute(state, "EditUniverses", new HashMap<>(Map.of("universeId", 2)))));
        JsonNode unknown = call("delete", Map.of("universeId", 2));
        JsonNode untaken = call("rename", Map.of("universeId", 2, "name", "Ops", "userId", "user1"));

        assertThat(none.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        assertThat(unknown.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(untaken.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(untaken.path("error").path("message").asText()).contains("userId");
        verify(universes, never()).rename(anyLong(), any());
    }

    @Test
    void theCardCarriesItsOpSoAPressComesBackToIt() throws Exception {
        JsonNode res = call("ASSEMBLE", Map.of("name", "Ops", "dbSourceIds", List.of(5)));

        assertThat(res.path("data").path("card").path("tool").asText()).isEqualTo("EditUniverses");
        assertThat(res.path("data").path("card").path("arguments").path("op").asText()).isEqualTo("assemble");
    }

    @Test
    void assigningOneselfIsSwitchingAndTheConversationStaysWhereItStarted() throws Exception {
        when(users.findLive(USER)).thenReturn(Optional.of(mock(User.class)));
        when(settings.assignedUniverseIdOf(USER)).thenReturn(1L);

        JsonNode res = call("assign", Map.of("universeId", 2, "userId", USER));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.toString()).contains("This is yourself", "new conversation");
        verify(scopeGuard).requireAssigner(2L, USER);
        verify(universes, never()).assign(anyLong(), any());
    }

    @Test
    void assigningAnUnknownPersonGetsNoCard() throws Exception {
        when(users.findLive("ghost")).thenReturn(Optional.empty());

        JsonNode res = call("assign", Map.of("universeId", 2, "userId", "ghost"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(universes, never()).assign(anyLong(), any());
    }

    @Test
    void assigningShowsWhereThePersonStandsNowAndWritesNothing() throws Exception {
        when(users.findLive("user1")).thenReturn(Optional.of(mock(User.class)));
        when(settings.assignedUniverseIdOf("user1")).thenReturn(1L);

        JsonNode res = call("assign", Map.of("universeId", 2, "userId", "user1", "confirm", true));

        JsonNode change = res.path("data").path("changes").get(0);
        assertThat(change.path("from").asText()).isEqualTo("Acme");
        assertThat(change.path("to").asText()).isEqualTo("Sales");
        verify(universes, never()).assign(anyLong(), any());
    }

    @Test
    void aUniverseThatCannotBeDissolvedGetsNoCard() throws Exception {
        JsonNode res = call("dissolve", Map.of("universeId", 1));

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        assertThat(res.path("error").path("message").asText()).contains("user1");
    }

    @Test
    void theDissolveCardCarriesNoNameEvenWhenTheAgentPassesOne() throws Exception {
        JsonNode res = call("dissolve", Map.of("universeId", 2, "name", "Sales"));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("card").path("arguments").has("name")).isFalse();
        assertThat(res.path("data").path("card").path("arguments").path("op").asText()).isEqualTo("dissolve");
        verify(universes, never()).delete(anyLong(), any());
    }

    @Test
    void aPressWithoutTheTypedNameDissolvesNothing() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode res = call("dissolve", Map.of("universeId", 2, "confirm", true));

        assertThat(res.path("error").path("code").asText()).isEqualTo("MISSING_ARGUMENT");
        verify(universes, never()).delete(anyLong(), any());
    }

    @Test
    void aPressDissolvesWithTheNameThePersonTyped() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode res = call("dissolve", Map.of("universeId", 2, "name", "Sales", "confirm", true));

        assertThat(res.path("success").asBoolean()).isTrue();
        verify(universes).delete(eq(2L), eq(Map.of("name", "Sales")));
    }

    @Test
    void restoringAConditionByEntryIdRaisesACardShowingBothAndWritesNothing() throws Exception {
        when(universes.assignmentConditions()).thenReturn(ok(Map.of(2L, "{{dept}} = 'B'")));
        when(checkpoints.resource("e-1")).thenReturn(ok(condition("e-1", 2L, "{{dept}} = 'A'", true)));

        JsonNode res = call("assignmentCondition", Map.of("universeId", 2, "entryId", "e-1", "confirm", true));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        JsonNode change = res.path("data").path("changes").get(0);
        assertThat(change.path("from").asText()).isEqualTo("{{dept}} = 'B'");
        assertThat(change.path("to").asText()).isEqualTo("{{dept}} = 'A'");
        verify(checkpoints, never()).restoreResource(any());
        verify(universes, never()).saveAssignmentCondition(anyLong(), any());
    }

    @Test
    void anotherUniversesEntryOrBothFormsGetNoCard() throws Exception {
        when(checkpoints.resource("e-1")).thenReturn(ok(condition("e-1", 1L, "{{dept}} = 'A'", true)));

        JsonNode other = call("assignmentCondition", Map.of("universeId", 2, "entryId", "e-1"));
        JsonNode both = call("assignmentCondition", Map.of("universeId", 2, "entryId", "e-1", "condition", ""));

        assertThat(other.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(both.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        verify(checkpoints, never()).restoreResource(any());
    }

    @Test
    void aPressRestoresTheConditionThroughTheResourcesVersionPath() throws Exception {
        state.setConfirmCardApply(true);
        when(checkpoints.resource("e-1")).thenReturn(ok(condition("e-1", 2L, "{{dept}} = 'A'", true)));
        when(checkpoints.restoreResource("e-1")).thenReturn(ok(condition("e-9", 2L, "{{dept}} = 'A'", false)));

        JsonNode res = call("assignmentCondition", Map.of("universeId", 2, "entryId", "e-1", "confirm", true));

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        verify(checkpoints).restoreResource("e-1");
        verify(universes, never()).saveAssignmentCondition(anyLong(), any());
    }

    @Test
    void withNoOneToPressNoCardIsRaised() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        JsonNode res = call("dissolve", Map.of("universeId", 2));

        assertThat(res.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
    }

    private JsonNode call(String op, Map<String, Object> args) throws Exception {
        Map<String, Object> withOp = new HashMap<>(args);
        withOp.put("op", op);
        return MAPPER.readTree(whenSuccess("EditUniverses", handler.execute(state, "EditUniverses", withOp)));
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    private static EntryView condition(String id, Long universeId, String condition, boolean restorable) {
        Entry e = new Entry(id, "2026-12-01T00:00:00Z", "user1", VersionItemKind.UNIVERSE_ASSIGNMENT,
                "assignment:" + universeId, "Universe " + universeId, universeId, Op.UPDATE, null,
                Map.of("condition", condition), List.of(), null, null);
        return new EntryView(e, "r" + id.substring(2), "universe", restorable, restorable ? null : "current", List.of());
    }

    private static UniverseDeletionSummary summary(Long id, String name, String blocked) {
        return UniverseDeletionSummary.builder().universeId(id).name(name).blocked(blocked).versions(3)
                .keptSessions(12).build();
    }
}
