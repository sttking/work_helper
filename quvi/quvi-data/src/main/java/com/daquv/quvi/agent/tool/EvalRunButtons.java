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
import com.daquv.quvi.dto.eval.EvalRunSummaryDto;
import com.daquv.quvi.entity.EvalRunStatus;
import com.daquv.quvi.i18n.Said;

/**
 * EditEval 의 op stop·delete — Eval 화면의 run 이력이 누르는 중지·삭제를 화면과 같은 컨트롤러로 부른다. 그 run 이 이 사람의
 * Universe 의 것인가는 컨트롤러가 잰다. 중지는 agent 가 바로 하고, 되돌릴 수 없는 삭제는 사람이 누르는 카드다.
 */
final class EvalRunButtons {

    static final String STOP = "stop";
    static final String DELETE = "delete";

    private final EvalExecutionController runs;

    EvalRunButtons(EvalExecutionController runs) {
        this.runs = runs;
    }

    String stop(Long runId) {
        EvalRunSummaryDto run = DocumentQueryReadHandler.dataOf(runs.getRunSummary(runId));
        if (run.getStatus() != EvalRunStatus.RUNNING) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Eval Run " + runId + " is "
                    + run.getStatus() + ", not RUNNING — there is nothing to stop.");
        }
        Map<String, Object> stopped = DocumentQueryReadHandler.dataOf(runs.stopRunById(runId));
        boolean closed = stopped != null && Boolean.TRUE.equals(stopped.get("closed"));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("runId", runId);
        data.put("closed", closed);
        data.put("message", closed
                ? "Stopped: the run now ends CANCELLED and takes no more answers. Results already judged stay — "
                        + "ReadEval view status with this runId reads them. The agent answering it is not told, so "
                        + "it may keep working until its next answer is refused."
                : "The run was no longer RUNNING when the stop arrived — it had already ended, so nothing changed.");
        return ToolResponse.success(data);
    }

    /** @param apply 확인 카드의 [적용] 이 부른 호출인가 */
    String delete(ToolState state, String toolName, EditEvalArgs args, boolean apply) {
        Long runId = args.runId();
        if (apply) {
            runs.deleteRun(runId);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("runId", runId);
            data.put("message", "Eval Run " + runId + " deleted with its results.");
            return ToolResponse.success(data);
        }
        if (!state.hasScreenForCards()) {
            return ToolResponse.error(ToolResponse.TOOL_NOT_AVAILABLE, "An Eval Run is deleted by a person pressing a "
                    + "card, so it cannot be done here. A person deletes it from the Eval screen's run history.");
        }
        EvalRunSummaryDto run = DocumentQueryReadHandler.dataOf(runs.getRunSummary(runId));
        // 지워도 도는 실행은 멈추지 않고 없는 run 에 결과를 쓴다 — 먼저 멈추게 한다.
        if (run.getStatus() == EvalRunStatus.RUNNING) {
            return ToolResponse.error(ToolResponse.PRECONDITION_NOT_MET, "Eval Run " + runId + " is still RUNNING — "
                    + "stop it first with op stop, then delete it.");
        }
        return ToolResponse.success(ConfirmRequiredData.forScreenOperation(List.of("Eval Run " + runId),
                List.of(ConfirmRequiredData.Change.named(Said.of("item.evalRunNo", "id", runId), what(run),
                        CardValue.word("value.deleted"))),
                CardSpeech.of(Said.of("lead.evalRun.delete", "id", runId), Said.of("effect.evalRun.delete")),
                "Eval screen", state, toolName, args));
    }

    private static Said what(EvalRunSummaryDto run) {
        List<Said> parts = new ArrayList<>();
        if (run.getLabel() != null) {
            parts.add(Said.data(run.getLabel()));
        }
        parts.add(CardValue.code("evalRunStatus", run.getStatus()).said());
        parts.add(Said.of("value.evalRun.started", "at", run.getStartedAt()));
        if (run.getBranchName() != null) {
            parts.add(Said.of("value.evalRun.on", "branch", run.getBranchName()));
        }
        parts.add(Said.of("value.evalRun.cases", "n", run.getTotalCount() == null ? 0 : run.getTotalCount()));
        return Said.list(parts);
    }
}
