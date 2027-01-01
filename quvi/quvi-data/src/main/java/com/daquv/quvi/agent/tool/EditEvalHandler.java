package com.daquv.quvi.agent.tool;

import java.util.List;

import com.daquv.quvi.agent.tool.dto.EditEvalArgs;
import com.daquv.quvi.controller.EvalExecutionController;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;

/**
 * EditEval tool 핸들러 — Eval 화면의 Eval Run 관리. op stop·delete 는 화면의 run 이력이 하는 중지·삭제다
 * ({@link EvalRunButtons}). op import 는 화면의 Eval Case 파일 반입이다({@link EvalCaseImportCard}).
 *
 * <p>Eval Case 를 돌리는 op 는 없다 — 재는 것은 밖의 agent 가 Eval skill 로 도는 Eval Run 이고, agent 는 케이스마다 새 맥락을 띄울 수
 * 없어 그것을 스스로 돌지 않는다.
 */
public class EditEvalHandler extends AbstractToolHandler<ToolState, EditEvalArgs> {

    private static final String RUN = "run";
    private static final List<String> OPS = List.of(EvalRunButtons.STOP, EvalRunButtons.DELETE,
            EvalCaseImportCard.IMPORT);

    static final String NO_RUN = "EditEval does not run Eval Cases: they are measured by an Eval Run, where an agent "
            + "outside this server, connected over MCP, answers each case in a fresh context and the server judges it — the "
            + "person runs the Eval skill (StartEvalRun, SubmitEvalAnswer) from such an agent. Read its results with "
            + "ReadEval. EditEval takes op stop, delete or import.";

    private final SettingService quviSettingService;
    private final EvalRunButtons buttons;
    private final EvalCaseImportCard imports;

    public EditEvalHandler(SettingService quviSettingService) {
        this(quviSettingService, null, null, null);
    }

    /**
     * @param runs       Eval 화면의 컨트롤러 — null 이면 op stop·delete·import 를 거절한다
     * @param writeGuard null 이면(workspace 도) op import 를 거절한다
     */
    public EditEvalHandler(SettingService quviSettingService, EvalExecutionController runs,
                          VersionWriteGuard writeGuard, SessionWorkspaceService workspace) {
        super(EditEvalArgs.class);
        this.quviSettingService = quviSettingService;
        this.buttons = runs == null ? null : new EvalRunButtons(runs);
        this.imports = runs == null || writeGuard == null || workspace == null ? null
                : new EvalCaseImportCard(runs, writeGuard, workspace);
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.EDIT_EVAL.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, EditEvalArgs args) throws Exception {
        String given = args.op() == null ? "" : args.op().strip();
        if (given.isEmpty() || RUN.equalsIgnoreCase(given)) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, NO_RUN);
        }
        String op = OPS.stream().filter(o -> o.equalsIgnoreCase(given)).findFirst().orElse(null);
        if (op == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op `" + given + "` is not one of " + OPS);
        }
        // 카드의 [적용] 은 삭제와 반입만 실행한다 — 중지는 카드 없이 하는 op 다.
        if (state.isConfirmCardApply() && !EvalRunButtons.DELETE.equals(op) && !EvalCaseImportCard.IMPORT.equals(op)) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "A confirmation card only deletes an Eval Run or "
                    + "imports an Eval Case file; op " + op + " runs without a card.");
        }
        if (EvalCaseImportCard.IMPORT.equals(op)) {
            return importFile(state, toolName, args);
        }
        if (args.hasImportFields()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op " + op + " does not take file, "
                    + "overwriteExisting, ignoreRowOrder, ignoreColumnOrder, allowExtraColumn or tolerance; op import "
                    + "takes them");
        }
        return runButton(state, toolName, op, args);
    }

    private String runButton(ToolState state, String toolName, String op, EditEvalArgs args) {
        if (args.runId() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "runId is required — from ReadEval view runs");
        }
        if (buttons == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "op " + op + " is not available on this "
                    + "server; a person does it from the Eval screen's run history.");
        }
        if (EvalRunButtons.STOP.equals(op)) {
            return buttons.stop(args.runId());
        }
        // 카드는 op 를 화면의 철자로 싣는다 — 누름이 같은 op 로 돌아온다.
        return buttons.delete(state, toolName, EditEvalArgs.delete(op, args.runId()), state.confirms(args.confirm()));
    }

    private String importFile(ToolState state, String toolName, EditEvalArgs args) {
        if (args.runId() != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "op import does not take runId; it takes file, "
                    + "overwriteExisting, ignoreRowOrder, ignoreColumnOrder, allowExtraColumn and tolerance");
        }
        if (imports == null) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "op import is not available on this server; a "
                    + "person imports the file on the Eval screen.");
        }
        Long universeId = UniverseScope.universeIdOf(state, quviSettingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        return imports.press(state, toolName, args, universeId, state.confirms(args.confirm()));
    }
}
