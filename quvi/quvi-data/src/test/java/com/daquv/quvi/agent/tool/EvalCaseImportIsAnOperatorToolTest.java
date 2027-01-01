package com.daquv.quvi.agent.tool;

import static com.daquv.quvi.fixture.OutputSchemaConformance.whenSuccess;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.http.ResponseEntity;

import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.common.AgentState;
import com.daquv.quvi.controller.EvalExecutionController;
import com.daquv.quvi.dto.common.SuccessResponse;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.dto.eval.EvalCaseListResponse;
import com.daquv.quvi.entity.WorkflowType;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.eval.EvalCrudService;
import com.daquv.quvi.service.eval.casefile.EvalCaseFileService;
import com.daquv.quvi.service.eval.casefile.EvalCaseSheetFormat.FormOptions;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Purpose: invariant — importing Eval Cases from a file is not kept on the Eval screen alone: the agent's EditEval op
 * import reads a file of this conversation's workspace as the screen's import reads it and raises a card of what each
 * row would do (added, overwritten, refused), importing nothing whatever confirm the agent passes; only the card's
 * press runs the screen's import with the file and the values the card carried, and a file changed after the card is
 * not imported.
 *
 * Rule: UX-I20
 */
class EvalCaseImportIsAnOperatorToolTest {

    private static final TypeReference<Map<String, Object>> MAP = new TypeReference<>() {};
    private static final String PERSON = "user1";
    private static final String SESSION = "s-1";
    private static final String FILE = "cases.csv";
    // 행: 이미 #3 이 묻는 질문 · 새 질문 · 앞 행과 같은 질문
    private static final String SHEET = "question,goldSql\r\n"
            + "Monthly sales,SELECT 1\r\n"
            + "Sales by region,SELECT 2\r\n"
            + "Sales by region,SELECT 3\r\n";

    @TempDir
    Path tmp;

    private final EvalExecutionController controller = mock(EvalExecutionController.class);
    private final EvalCrudService crud = mock(EvalCrudService.class);
    private final SettingService settings = mock(SettingService.class);
    private SessionWorkspaceService workspace;
    private EditEvalHandler handler;
    private AgentState state;

    @BeforeEach
    void setUp() throws Exception {
        workspace = SessionWorkspaceService.at(tmp, 10L * 1024 * 1024, 7);
        workspace.put(PERSON, SESSION, FILE, SHEET.getBytes(StandardCharsets.UTF_8));
        when(settings.universeIdOf(PERSON)).thenReturn(1L);
        when(crud.getEvalCases(1L, 7L)).thenReturn(List.of(new EvalCaseListResponse(1L, List.of(
                EvalCaseListResponse.EvalCaseItem.builder().id(30).displayNo(3).inputQuestion("Monthly sales ")
                        .build()), null, 7L, true)));
        // 행의 판정은 화면의 반입이 쓰는 읽기 그대로다 — 그 아래 저장된 케이스 목록만 가짜다.
        EvalCaseFileService files = new EvalCaseFileService(crud);
        when(controller.planEvalCaseImport(anyString(), any(), anyLong(), anyLong(), any()))
                .thenAnswer(inv -> files.plan(inv.getArgument(0), inv.getArgument(1), inv.getArgument(2),
                        inv.getArgument(3), inv.getArgument(4)));
        handler = new EditEvalHandler(settings, controller, mock(VersionWriteGuard.class), workspace);
        state = new AgentState();
        state.setUserId(PERSON);
        state.setSessionId(SESSION);
        state.setVersionId(7L);
    }

    @Test
    void theAgentsCallRaisesACardOfWhatEachRowWouldDoAndImportsNothingEvenWithConfirm() throws Exception {
        JsonNode res = call(Map.of("op", "import", "file", FILE, "overwriteExisting", true, "confirm", true));

        JsonNode data = res.path("data");
        assertThat(data.path("confirmRequired").asBoolean()).as(res.toString()).isTrue();
        assertThat(data.path("changes")).extracting(c -> c.path("to").asText()).containsExactly(
                "refused: an earlier row of the file asks the same question",
                "overwritten by this row",
                "new Eval Case");
        assertThat(data.path("changes").findValuesAsText("from")).contains("Eval Case #3");
        verify(controller, never()).importEvalCaseFile(anyString(), any(), anyLong(), anyLong(), any(), any());
    }

    @Test
    void withoutOverwriteARowAnExistingCaseAsksIsRefusedOnTheCard() throws Exception {
        JsonNode res = call(Map.of("op", "import", "file", FILE));

        assertThat(res.path("data").path("changes").findValuesAsText("to"))
                .contains("refused: that case already asks this question", "new Eval Case")
                .doesNotContain("overwritten by this row");
    }

    @Test
    void aPressRunsTheScreensImportWithTheFileAndValuesTheCardCarried() throws Exception {
        Map<String, Object> card = cardArguments(Map.of("op", "import", "file", FILE, "overwriteExisting", true,
                "ignoreRowOrder", true, "tolerance", 0.5));
        when(controller.importEvalCaseFile(eq(FILE), any(), eq(1L), eq(7L), any(), anyBoolean()))
                .thenReturn(ResponseEntity.ok(SuccessResponse.success(new AddEvalCasesResponse(true, "ok", 1, 1, null,
                        List.of(new AddEvalCasesResponse.ParsedRowResult(4, "Sales by region", "중복")),
                        List.of(new AddEvalCasesResponse.AddedCase(31, 4))))));

        JsonNode press = press(card);

        assertThat(press.path("success").asBoolean()).as(press.toString()).isTrue();
        assertThat(press.path("data").path("added").asInt()).isEqualTo(1);
        assertThat(press.path("data").path("overwritten").asInt()).isEqualTo(1);
        assertThat(press.path("data").path("addedCaseNumbers").toString()).isEqualTo("[4]");
        assertThat(press.path("data").path("refusedRows").findValuesAsText("row")).containsExactly("4");
        verify(controller).importEvalCaseFile(eq(FILE), eq(SHEET.getBytes(StandardCharsets.UTF_8)), eq(1L),
                eq(7L), eq(new FormOptions(true, null, null, 0.5)), eq(true));
    }

    @Test
    void aFileChangedAfterTheCardIsNotImported() throws Exception {
        Map<String, Object> card = cardArguments(Map.of("op", "import", "file", FILE));
        Files.writeString(workspace.resolve(PERSON, SESSION, FILE).orElseThrow(),
                SHEET + "Sales by product,SELECT 4\r\n");

        JsonNode press = press(card);

        assertThat(press.path("error").path("code").asText()).as(press.toString())
                .isEqualTo(ToolResponse.PRECONDITION_NOT_MET);
        verify(controller, never()).importEvalCaseFile(anyString(), any(), anyLong(), anyLong(), any(), any());
    }

    @Test
    void aTurnNoPersonCanPressGetsNoCard() throws Exception {
        state.setWorkflowType(WorkflowType.BOT_TRIGGER);

        JsonNode res = call(Map.of("op", "import", "file", FILE));

        assertThat(res.path("error").path("code").asText()).as(res.toString())
                .isEqualTo(ToolResponse.TOOL_NOT_AVAILABLE);
        verify(controller, never()).planEvalCaseImport(anyString(), any(), anyLong(), anyLong(), any());
    }

    private Map<String, Object> cardArguments(Map<String, Object> args) throws Exception {
        JsonNode res = call(args);
        assertThat(res.path("data").path("confirmRequired").asBoolean()).as(res.toString()).isTrue();
        return JsonMappers.DEFAULT.convertValue(res.path("data").path("card").path("arguments"), MAP);
    }

    private JsonNode press(Map<String, Object> card) throws Exception {
        state.setConfirmCardApply(true);
        Map<String, Object> args = new HashMap<>(card);
        args.put("confirm", true);
        return call(args);
    }

    private JsonNode call(Map<String, Object> args) throws Exception {
        return JsonMappers.DEFAULT.readTree(whenSuccess(ToolName.EDIT_EVAL.wire(), handler.execute(state, ToolName.EDIT_EVAL.wire(), args)));
    }
}
