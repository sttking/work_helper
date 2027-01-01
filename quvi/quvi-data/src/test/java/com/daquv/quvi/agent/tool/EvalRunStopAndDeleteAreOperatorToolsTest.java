package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.controller.EvalExecutionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.agent.ConfirmCardApplyService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Purpose: invariant — stopping and deleting an Eval Run are not kept on the Eval screen alone: the agent's EditEval
 * stops a RUNNING run by its id through the screen's own path, whoever started it, and deleting one only raises a card —
 * the agent's call deletes nothing, a confirm it passes does not count as a press, and only the card's Apply deletes.
 *
 * Rule: UX-I20
 */
class EvalRunStopAndDeleteAreOperatorToolsTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final EvalExecutionController runs = mock(EvalExecutionController.class);
    private EditEvalHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() {
        handler = new EditEvalHandler(mock(SettingService.class), runs, null, null);
        state = new AgentState();
        state.setUserId("user1");
        state.setVersionId(7L);
    }

    @Test
    void aRunningRunStopsThroughTheScreensPath() throws Exception {
        summary(41L, EvalRunStatus.RUNNING);
        when(runs.stopRunById(41L)).thenReturn(ok(Map.<String, Object>of("runId", 41L, "closed", true)));

        JsonNode res = call(Map.of("op", "stop", "runId", 41));

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        assertThat(res.path("data").path("closed").asBoolean()).isTrue();
        verify(runs).stopRunById(41L);
    }

    @Test
    void aRunThatIsNotRunningIsNotStopped() throws Exception {
        summary(41L, EvalRunStatus.COMPLETED);

        JsonNode res = call(Map.of("op", "stop", "runId", 41));

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
        verify(runs, never()).stopRunById(anyLong());
    }

    @Test
    void deletingRaisesACardCarryingItsOpAndDeletesNothing() throws Exception {
        summary(41L, EvalRunStatus.COMPLETED);

        JsonNode res = call(Map.of("op", "delete", "runId", 41, "confirm", true));

        assertThat(res.path("data").path("confirmRequired").asBoolean()).as(res.toString()).isTrue();
        JsonNode card = res.path("data").path("card");
        assertThat(card.path("tool").asText()).isEqualTo("EditEval");
        assertThat(card.path("arguments").path("op").asText()).isEqualTo("delete");
        assertThat(card.path("arguments").path("runId").asLong()).isEqualTo(41L);
        verify(runs, never()).deleteRun(anyLong());
    }

    @Test
    void theCardsApplyDeletesTheRun() throws Exception {
        state.setConfirmCardApply(true);
        when(runs.deleteRun(41L)).thenReturn(ok((Void) null));

        JsonNode res = call(Map.of("op", "delete", "runId", 41, "confirm", true));

        assertThat(res.path("success").asBoolean()).as(res.toString()).isTrue();
        verify(runs).deleteRun(41L);
    }

    @Test
    void aRunningRunGetsNoDeleteCard() throws Exception {
        summary(41L, EvalRunStatus.RUNNING);

        JsonNode res = call(Map.of("op", "delete", "runId", 41));

        assertThat(res.path("error").path("code").asText()).isEqualTo("PRECONDITION_NOT_MET");
    }

    @Test
    void withNoOneToPressNoDeleteCardIsRaised() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        JsonNode res = call(Map.of("op", "delete", "runId", 41));

        assertThat(res.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
        verify(runs, never()).deleteRun(anyLong());
    }

    @Test
    void aCardPressOnlyDeletes() throws Exception {
        state.setConfirmCardApply(true);

        JsonNode stop = call(Map.of("op", "stop", "runId", 41, "confirm", true));
        JsonNode run = call(Map.of("op", "run", "confirm", true));

        assertThat(stop.path("error").path("code").asText()).isEqualTo("INVALID_ARGUMENT");
        assertThat(run.path("error").path("code").asText()).isEqualTo("TOOL_NOT_AVAILABLE");
        verify(runs, never()).stopRunById(anyLong());
    }

    @Test
    void theDeleteCardIsAppliedOutsideTheBranch() {
        assertThat(ConfirmCardApplyService.writesVersion(ToolName.EDIT_EVAL.wire(), Map.of("op", "delete")))
                .isFalse();
    }

    private void summary(Long runId, EvalRunStatus status) {
        EvalRunSummaryDto dto = EvalRunSummaryDto.builder().id(runId).status(status).label("agent run #1")
                .startedAt(LocalDateTime.of(2026, 12, 1, 9, 0)).totalCount(12).build();
        when(runs.getRunSummary(runId)).thenReturn(ok(dto));
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        return MAPPER.readTree(whenSuccess("EditEval", handler.execute(state, "EditEval", new HashMap<>(args))));
    }

    private static <T> ResponseEntity<SuccessResponse<T>> ok(T data) {
        return ResponseEntity.ok(SuccessResponse.success(data));
    }
}
