package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.controller.DocumentController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.document.DocumentQueryDtos;
import com.daquv.quvi.dto.universe.UniverseSourceDto;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.document.DocumentEntryService;
import com.daquv.quvi.service.document.DocumentQueryService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — registering, changing, withdrawing and refreshing a Document Query from the agent (EditDocument's
 * ops) only raise a card: the agent's call writes nothing and a confirm it passes does not count as a press, what the
 * screen refuses is refused before a card goes up, the card shows the Documents a change would retire before anyone
 * presses it, and only the press runs the Semantic Layer screen's controller. The refresh card reads only a missing
 * statement as "not on active main": a role refusal answers as one, and a server-side failure is left to the
 * dispatcher.
 *
 * Rule: UX-I20, MSF-C16, DOC-C7, MSF-C12
 */
class DocumentQueryCardHandlerTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final long BRANCH = 7L;
    private static final String SQL = "SELECT id AS doc_key, memo AS body FROM notes";

    private final DocumentController documents = mock(DocumentController.class);
    private final DocumentQueryService queries = mock(DocumentQueryService.class);
    private final SettingService settings = mock(SettingService.class);
    private EditDocumentHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new EditDocumentHandler(mock(DocumentEntryService.class), settings,
                new DocumentQueryCardHandler(documents, queries, settings), null);
        state = new AgentState();
        state.setUserId("user1");
        state.setVersionId(BRANCH);
        when(settings.universeIdOf("user1")).thenReturn(1L);
        when(documents.sources()).thenReturn(ok(List.of(UniverseSourceDto.builder().universeSourceId(3L)
                .label("warehouse").build())));
        when(documents.list(BRANCH)).thenReturn(ok(List.of(view(11L, "Minutes", 5, SQL))));
        when(documents.get(11L, BRANCH)).thenReturn(ok(view(11L, "Minutes", 5, SQL)));
        when(documents.preview(eq(BRANCH), any())).thenReturn(ok(preview(12, 0, null)));
    }

    @Test
    void registeringRaisesACardAndSavesNothingEvenWithConfirmPassed() throws Exception {
        JsonNode res = call("registerQuery", Map.of("name", "Claims", "description", "Claim notes",
                "sql", SQL, "universeSourceId", 3, "confirm", true));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("changes").toString()).contains("Claims", "warehouse", "12");
        verify(documents, never()).create(anyLong(), any());
    }

    @Test
    void aStatementWhoseKeyRepeatsGetsNoCard() throws Exception {
        when(documents.preview(eq(BRANCH), any())).thenReturn(ok(preview(12, 2, null)));

        JsonNode res = call("registerQuery", Map.of("name", "Claims", "description", "Claim notes",
                "sql", SQL, "universeSourceId", 3));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("data").isMissingNode()).isTrue();
    }

    @Test
    void aNameTheVersionAlreadyHasGetsNoCard() throws Exception {
        JsonNode res = call("registerQuery", Map.of("name", "Minutes", "description", "Claim notes",
                "sql", SQL, "universeSourceId", 3));

        assertThat(res.path("error").path("code").asText()).isEqualTo("DUPLICATE_NAME");
        verify(documents, never()).preview(anyLong(), any());
    }

    @Test
    void aPressRegistersThroughTheScreensControllerOnTheBranch() throws Exception {
        when(documents.create(eq(BRANCH), any())).thenReturn(ok(new DocumentQueryDtos.SaveResult(true,
                view(12L, "Claims", 0, SQL), preview(12, 0, null))));
        state.setConfirmCardApply(true);

        JsonNode res = call("registerQuery", Map.of("name", "Claims", "description", "Claim notes",
                "sql", SQL, "universeSourceId", 3, "confirm", true));

        assertThat(res.path("success").asBoolean()).isTrue();
        verify(documents).create(eq(BRANCH), argThat(r -> "Claims".equals(r.name()) && r.operatorUserId() == null));
    }

    @Test
    void aChangedStatementShowsTheDocumentsItWouldRetireBeforeThePress() throws Exception {
        String narrower = SQL + " WHERE kind = 'A'";
        when(queries.previewEdit(eq(1L), eq(BRANCH), eq(11L), any(), eq("user1")))
                .thenReturn(preview(8, 0, 4));

        JsonNode res = call("editQuery", Map.of("id", 11, "sql", narrower));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).isTrue();
        assertThat(res.path("data").path("changes").toString()).contains("Documents retiring", "\"to\":\"4\"");
        verify(documents, never()).update(anyLong(), anyLong(), any());
    }

    @Test
    void thePressOfAnEditCarriesTheRetirementConfirmation() throws Exception {
        when(documents.update(eq(11L), eq(BRANCH), any())).thenReturn(ok(new DocumentQueryDtos.SaveResult(true,
                view(11L, "Minutes", 5, SQL), preview(8, 0, 4))));
        state.setConfirmCardApply(true);

        call("editQuery", Map.of("id", 11, "sql", SQL + " WHERE kind = 'A'", "confirm", true));

        verify(documents).update(eq(11L), eq(BRANCH), argThat(r -> Boolean.TRUE.equals(r.confirmRetire())
                && "Minutes".equals(r.name()) && r.sql().endsWith("'A'")));
    }

    @Test
    void anotherDocumentKeyWhileDocumentsStandGetsNoCard() throws Exception {
        when(queries.previewEdit(eq(1L), eq(BRANCH), eq(11L), any(), eq("user1"))).thenReturn(
                new DocumentQueryDtos.Preview(List.of("doc_key_1", "doc_key_2"), false, List.of(), 8, false, 0, 0,
                        List.of(), List.of(), 5));

        JsonNode res = call("editQuery", Map.of("id", 11, "sql", "SELECT a AS doc_key_1, b AS doc_key_2,"
                + " memo AS body FROM notes"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(res.path("error").path("message").asText()).contains("withdrawQuery");
    }

    @Test
    void anEditThatChangesNothingIsRefused() throws Exception {
        JsonNode res = call("editQuery", Map.of("id", 11, "newName", "Minutes"));

        assertThat(res.path("error").path("code").asText()).isEqualTo("NO_OP_EDIT");
    }

    @Test
    void withdrawingShowsHowManyDocumentsRetireAndDeletesNothing() throws Exception {
        JsonNode res = call("withdrawQuery", Map.of("id", 11, "confirm", true));

        assertThat(res.path("data").path("changes").toString()).contains("Documents retiring", "\"to\":\"5\"");
        // a Branch is never reverted — the way back is discard before the merge, a revert of main after it
        assertThat(res.path("data").path("message").asText())
                .contains("discarding this change on the Branch", "a revert of main")
                .doesNotContain("revert of the Branch");
        verify(documents, never()).delete(anyLong(), anyLong());
    }

    @Test
    void aStatementNotYetOnMainGetsNoRefreshCard() throws Exception {
        when(documents.get(eq(11L), isNull())).thenThrow(new BusinessException(ExceptionMessage.NOT_FOUND, "none"));

        JsonNode res = call("indexQuery", Map.of("id", 11));

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(documents, never()).index(anyLong());
    }

    @Test
    void aRoleRefusalOnTheRefreshCardIsNotReadAsNotMerged() throws Exception {
        when(documents.get(eq(11L), isNull())).thenThrow(new BusinessException(ExceptionMessage.NOT_AUTHORIZED));

        JsonNode res = call("indexQuery", Map.of("id", 11));

        assertThat(res.path("error").path("code").asText()).isEqualTo("NOT_AUTHORIZED");
        assertThat(res.path("error").path("message").asText()).doesNotContain("active main");
    }

    @Test
    void aServerSideFailureOnTheRefreshCardIsLeftToTheDispatcher() {
        BusinessException failure = new BusinessException(ExceptionMessage.INTERNAL_ERROR, "boom");
        when(documents.get(eq(11L), isNull())).thenThrow(failure);

        assertThatThrownBy(() -> call("indexQuery", Map.of("id", 11))).isSameAs(failure);
    }

    @Test
    void aPressRefreshesThroughTheScreensController() throws Exception {
        when(documents.index(11L)).thenReturn(ok(Map.<String, Object>of("status", "BUSY")));
        state.setConfirmCardApply(true);

        JsonNode res = call("indexQuery", Map.of("id", 11, "confirm", true));

        assertThat(res.path("data").path("message").asText()).contains("Nothing ran");
        verify(documents).index(11L);
    }

    @Test
    void withNoOneToPressNoCardIsRaised() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        JsonNode res = call("withdrawQuery", Map.of("id", 11));

        assertThat(res.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
    }

    private JsonNode call(String op, Map<String, Object> args) throws Exception {
        Map<String, Object> withOp = new HashMap<>(args);
        withOp.put("op", op);
        return MAPPER.readTree(whenSuccess("EditDocument", handler.execute(state, "EditDocument", withOp)));
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }

    private static DocumentQueryDtos.View view(long id, String name, long standing, String sql) {
        return new DocumentQueryDtos.View(id, name, "Meeting notes", 3L, "user1", List.of("doc_key"), false,
                "OK", null, null, standing, 0, null, null, sql);
    }

    private static DocumentQueryDtos.Preview preview(int documents, int duplicateKeys, Integer retiring) {
        return new DocumentQueryDtos.Preview(List.of("doc_key"), false, List.of(), documents, false, duplicateKeys, 0,
                List.of(), List.of(), retiring);
    }
}
