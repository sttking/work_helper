package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.CardSpeech;
import com.daquv.quvi.agent.tool.dto.CardValue;
import com.daquv.quvi.agent.tool.dto.ConfirmRequiredData;
import com.daquv.quvi.agent.tool.dto.EditEvalArgs;
import com.daquv.quvi.controller.EvalExecutionController;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse;
import com.daquv.quvi.dto.eval.AddEvalCasesResponse.ParsedRowResult;
import com.daquv.quvi.exception.RejectedRowsException;
import com.daquv.quvi.i18n.Said;
import com.daquv.quvi.service.sl.VersionWriteGuard;
import com.daquv.quvi.service.eval.casefile.EvalCaseFileService.PlannedRow;
import com.daquv.quvi.service.eval.casefile.EvalCaseSheetFormat.FormOptions;
import com.daquv.quvi.service.workspace.SessionWorkspaceService;

/**
 * EditEval 의 op import — Eval 화면의 Eval Case 파일 반입을 이 대화의 작업 공간 파일로 한다. 첫 호출은 파일을 화면의 반입과
 * 같이 읽어 행마다 새 케이스·덮어쓸 케이스·거절될 행을 카드에 세우기만 하고, 카드를 누른 사람의 호출이 화면과 같은 컨트롤러로 그
 * 사람의 역할로 반입한다. 파일 내용은 호출 인자에 실리지 않는다 — 파일 이름과 지문만 카드에 실린다.
 */
final class EvalCaseImportCard {

    static final String IMPORT = "import";
    private static final String SCREEN = "Eval screen";
    // 카드에 한 줄씩 보이는 행의 수 — 나머지는 effect 의 수로만 선다. 확정 뒤 결과에 싣는 거절 행도 같은 이유로 자른다.
    static final int CARD_ROWS = 50;
    private static final int QUESTION_CHARS = 80;

    private final EvalExecutionController controller;
    private final VersionWriteGuard writeGuard;
    private final SessionWorkspaceService workspace;

    EvalCaseImportCard(EvalExecutionController controller, VersionWriteGuard writeGuard,
                       SessionWorkspaceService workspace) {
        this.controller = controller;
        this.writeGuard = writeGuard;
        this.workspace = workspace;
    }

    /**
     * @param universeId 이 대화의 사람이 선 Universe — null 이면 부르지 않는다
     * @param apply      확인 카드의 [적용] 이 부른 호출인가
     */
    String press(ToolState state, String toolName, EditEvalArgs args, Long universeId, boolean apply) {
        if (!apply && !state.hasScreenForCards()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "An Eval Case file import is applied by a person "
                    + "pressing a card, so it cannot be done here. A person imports the file on the " + SCREEN + ".");
        }
        // Eval Case 는 Version 에 산다 — main 위의 대화는 Branch 를 열어야 하고, 카드가 싣는 versionId 가 그 Branch 이도록
        // versionId 를 읽기 전에 연다(BranchWriteTools.HANDLER_GATED: op run 은 Branch 를 열지 않는다).
        String required = state.branchRequired();
        if (required != null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, required);
        }
        state.beforeBranchWrite();
        Long versionId = state.getVersionId();
        if (versionId == null) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "versionId is not set");
        }
        // [적용] 은 대화 밖에서 돈다 — 카드를 세울 때의 작업 공간을 카드가 들고 간다. 첫 호출은 agent 가 준 값을 읽지 않는다.
        WorkspaceFiles.CardFile read = WorkspaceFiles.readForCard(workspace, state, args.file(), apply,
                args.sessionId());
        if (read.error() != null) {
            return read.error();
        }
        if (apply) {
            String changed = WorkspaceFiles.changedSinceCard(read, args.sha256());
            return changed != null ? changed : commit(read, universeId, versionId, args);
        }
        String file = read.name();
        FormOptions form = formOf(args);
        List<PlannedRow> plan;
        try {
            // 화면의 반입이 거절할 것 — 쓰기 역할과 쓸 수 있는 Branch(PR 이 열린 Branch 는 아니다). 그 밖의 업무 예외는
            // 잡지 않는다: 역할·범위·Version 상태·서버 쪽 실패를 가르는 것은 AbstractToolHandler 다.
            writeGuard.checkWritable(versionId);
            plan = controller.planEvalCaseImport(file, read.bytes(), universeId, versionId, form);
        } catch (RejectedRowsException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'" + file + "' was not read: " + e.getMessage()
                    + rowReasons(e) + " Nothing was imported.");
        }
        boolean overwrite = Boolean.TRUE.equals(args.overwriteExisting());
        EditEvalArgs card = EditEvalArgs.importCard(IMPORT, file, overwrite, args.ignoreRowOrder(),
                args.ignoreColumnOrder(), args.allowExtraColumn(), args.tolerance(), state.getSessionId(),
                read.sha256());
        return card(state, toolName, file, plan, overwrite, form, card);
    }

    private String card(ToolState state, String toolName, String file, List<PlannedRow> plan,
                        boolean overwrite, FormOptions form, EditEvalArgs card) {
        List<ConfirmRequiredData.Change> refusedRows = new ArrayList<>();
        List<ConfirmRequiredData.Change> overwrittenRows = new ArrayList<>();
        List<ConfirmRequiredData.Change> addedRows = new ArrayList<>();
        for (PlannedRow r : plan) {
            Said target = Said.of("item.fileRow", "n", r.row(), "question", shortened(r.question()));
            if (r.repeated()) {
                refusedRows.add(ConfirmRequiredData.Change.named(target, null,
                        CardValue.word("value.evalImport.repeated")));
            } else if (r.sameQuestion().isEmpty()) {
                addedRows.add(ConfirmRequiredData.Change.named(target, null, CardValue.word("value.evalImport.new")));
            } else if (!overwrite) {
                refusedRows.add(ConfirmRequiredData.Change.named(target, "Eval Case #" + r.sameQuestion().get(0),
                        CardValue.word("value.evalImport.taken")));
            } else if (r.sameQuestion().size() > 1) {
                refusedRows.add(ConfirmRequiredData.Change.named(target,
                        r.sameQuestion().stream().map(no -> "Eval Case #" + no).toList(),
                        CardValue.word("value.evalImport.several")));
            } else {
                overwrittenRows.add(ConfirmRequiredData.Change.named(target,
                        "Eval Case #" + r.sameQuestion().get(0), CardValue.word("value.evalImport.overwritten")));
            }
        }
        if (addedRows.isEmpty() && overwrittenRows.isEmpty()) {
            return ToolResponse.error(ToolResponse.NO_OP_EDIT, "Nothing in '" + file + "' would be imported: every "
                    + "one of its " + plan.size() + " rows would be refused — " + (overwrite ? "" : "a case on this "
                    + "Branch already asks its question (overwriteExisting true overwrites it), or ")
                    + "an earlier row asks the same question. Nothing was imported.");
        }
        List<ConfirmRequiredData.Change> changes = new ArrayList<>();
        for (List<ConfirmRequiredData.Change> group : List.of(refusedRows, overwrittenRows, addedRows)) {
            for (ConfirmRequiredData.Change c : group) {
                if (changes.size() < CARD_ROWS) {
                    changes.add(c);
                }
            }
        }
        Said effect = Said.all(Said.of("effect.evalImport", "added", addedRows.size(), "overwritten",
                        overwrittenRows.size(), "refused", refusedRows.size()),
                overwrittenRows.isEmpty() ? null : Said.of("effect.evalImport.overwrites"), formNote(form),
                Said.of("effect.evalImport.checkedAgain"),
                plan.size() <= CARD_ROWS ? null : Said.of("effect.evalImport.firstRowsOnly", "n", CARD_ROWS));
        return ToolResponse.success(ConfirmRequiredData.forScreenOperation(List.of(file), changes,
                CardSpeech.of(Said.of("lead.evalImport", "file", file), effect), SCREEN, state, toolName, card));
    }

    private String commit(WorkspaceFiles.CardFile read, Long universeId, Long versionId, EditEvalArgs args) {
        String file = read.name();
        AddEvalCasesResponse result;
        try {
            result = DocumentQueryReadHandler.dataOf(controller.importEvalCaseFile(file, read.bytes(), universeId,
                    versionId, formOf(args), Boolean.TRUE.equals(args.overwriteExisting())));
        } catch (RejectedRowsException e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "'" + file + "' was not imported: "
                    + e.getMessage() + rowReasons(e) + " Nothing was imported.");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("message", "Imported '" + file + "' into this Branch on the " + SCREEN + "'s path.");
        data.put("added", result == null || result.getAddedCount() == null ? 0 : result.getAddedCount());
        data.put("overwritten", result == null || result.getUpdatedCount() == null ? 0 : result.getUpdatedCount());
        List<Integer> numbers = result == null || result.getAddedCases() == null ? List.of()
                : result.getAddedCases().stream().map(AddEvalCasesResponse.AddedCase::getDisplayNo).toList();
        data.put("addedCaseNumbers", numbers);
        List<Map<String, Object>> refused = refused(result == null ? null : result.getDetails());
        data.put("refused", refused.size());
        if (!refused.isEmpty()) {
            data.put("refusedRows", refused.subList(0, Math.min(CARD_ROWS, refused.size())));
            if (refused.size() > CARD_ROWS) {
                data.put("refusedRowsNote", "refusedRows lists the first " + CARD_ROWS + " by file row.");
            }
        }
        return ToolResponse.success(data);
    }

    private static List<Map<String, Object>> refused(List<ParsedRowResult> details) {
        List<Map<String, Object>> out = new ArrayList<>();
        for (ParsedRowResult d : details == null ? List.<ParsedRowResult>of() : details) {
            if (d.getErrorMessage() != null && !d.getErrorMessage().isBlank()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("row", d.getIndex());
                row.put("question", shortened(d.getInputQuestion()));
                row.put("reason", d.getErrorMessage());
                out.add(row);
            }
        }
        return out;
    }

    // 파일 전체가 거절될 때의 행별 까닭 — 어느 행을 고칠지 모르면 같은 파일을 다시 들이게 된다.
    private static String rowReasons(RejectedRowsException e) {
        if (!(e.getData() instanceof AddEvalCasesResponse r)) {
            return "";
        }
        List<String> rows = refused(r.getDetails()).stream().limit(10)
                .map(m -> "row " + m.get("row") + ": " + m.get("reason")).toList();
        return rows.isEmpty() ? "" : " (" + String.join("; ", rows) + ")";
    }

    private static FormOptions formOf(EditEvalArgs args) {
        return new FormOptions(args.ignoreRowOrder(), args.ignoreColumnOrder(), args.allowExtraColumn(),
                args.tolerance());
    }

    private static Said formNote(FormOptions form) {
        List<Said> given = new ArrayList<>();
        addOption(given, "item.ignoreRowOrder", form.ignoreRowOrder());
        addOption(given, "item.ignoreColumnOrder", form.ignoreColumnOrder());
        addOption(given, "item.allowExtraColumn", form.allowExtraColumn());
        addOption(given, "item.tolerance", form.tolerance());
        return given.isEmpty() ? Said.of("effect.evalImport.globalOptions")
                : Said.of("effect.evalImport.givenOptions", "options", Said.list(given));
    }

    private static void addOption(List<Said> given, String key, Object value) {
        if (value != null) {
            given.add(Said.of("value.option", "name", Said.of(key), "value", CardValue.of(value).said()));
        }
    }

    private static String shortened(String question) {
        String q = question == null ? "" : question.strip();
        return q.length() <= QUESTION_CHARS ? q : q.substring(0, QUESTION_CHARS) + "…";
    }
}
