package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.SuggestEditEvalCaseArgs;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;
import com.daquv.quvi.service.eval.EvalCrudService;

/**
 * SuggestEditEvalCase — Eval Case 의 칸(질문·Gold SQL·대체 Gold·후속 turn·결과 비교·성능 한도·설명)을 바꾸자고 <b>제안만</b>
 * 한다. 아무것도 쓰지 않는다.
 *
 * <p>Eval Case 는 정답 기준이고, 반영된 뒤에는 그것을 재는 것이 없다. agent 가
 * 직접 바꿀 수 있으면 Semantic Layer 를 고치는 대신 기준을 고치는 길이 열린다 — 그래서 쓰기는 사람의 클릭 하나로만
 * 일어난다. 콘솔에서는 결과가 카드로 그려지고 사람이 [Apply] 를 누르면 web_quvi 가 그 사람으로 부분 변경 API 를
 * 부른다. MCP 에는 카드를 그릴 화면이 없어 Suggestion 큐에 남기고, 운영자가 Suggestions 화면에서 판정한다.
 */
public class SuggestEditEvalCaseHandler extends AbstractToolHandler<ToolState, SuggestEditEvalCaseArgs> {

    private final TextStoreService textStoreService;
    private final EvalCrudService evalCrudService;
    private final EvalCaseTarget target;

    /** @param suggestionService null 이면 MCP 로 온 제안을 받지 못한다(NOT_CONFIGURED) — 콘솔 카드는 그대로 선다 */
    public SuggestEditEvalCaseHandler(SettingService settingService, EvalCaseRepository evalCaseRepository,
                                      TextStoreService textStoreService, EvalCaseVersionService evalCaseVersionService,
                                      EvalCrudService evalCrudService, AgentSuggestionService suggestionService) {
        super(SuggestEditEvalCaseArgs.class);
        this.textStoreService = textStoreService;
        this.evalCrudService = evalCrudService;
        this.target = new EvalCaseTarget(settingService, evalCaseRepository, textStoreService, evalCaseVersionService,
                suggestionService);
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.SUGGEST_EDIT_EVAL_CASE.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, SuggestEditEvalCaseArgs args) {
        if (args == null || args.evalCaseId() == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "evalCaseId is required — the displayNo from ReadEval view status");
        }
        if (args.reason() == null || args.reason().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "reason is required — the operator decides on it");
        }
        EvalCaseTarget.Found found = target.byDisplayNo(state, args.evalCaseId());
        if (found.error() != null) {
            return found.error();
        }
        return card(state, found.evalCase(), null, EvalCaseCardFields.values(args), args.reason(), args.said(), null,
                null, null);
    }

    /**
     * 큐의 Suggestion 으로 세우는 판정 카드. 케이스는 번호가 아니라 제안 당시의 질문으로 이 대화가 선 version 에서 다시 찾는다.
     * 케이스가 없거나 이미 같은 값이어도 카드는 서고, 그 까닭은 {@code note} 로 실린다.
     */
    String reviewCard(ToolState state, Map<String, Object> arguments, String reason, String said,
                      String suggestionId, Suggestion.Source source) {
        EvalCaseTarget.Found found = target.byQuestion(state, arguments);
        if (found.error() != null) {
            return found.error();
        }
        Map<String, Object> values = new LinkedHashMap<>(arguments);
        values.keySet().removeAll(List.of(AgentSuggestionService.CASE_QUESTION, "evalCaseId", "confirm"));
        Map<String, Object> carried = new LinkedHashMap<>(arguments);
        carried.remove("confirm");
        Object asked = arguments.get(AgentSuggestionService.CASE_QUESTION);
        return card(state, found.evalCase(), found.gone() == null ? null : new Gone(asked == null ? null
                : asked.toString(), found.gone()), values, reason, said, suggestionId, source, carried);
    }

    // 질문으로 찾던 케이스가 이 version 에 없다 — 카드는 제안 당시의 질문과 그 까닭을 보인다.
    private record Gone(String question, String note) {}

    // t 와 gone 중 하나만 null 이 아니다.
    // carried: 큐의 판정 카드가 [Apply] 에 그대로 실어 보낼 인자 — 카드에 보인 칸이 곧 실행되는 칸이다.
    private String card(ToolState state, EvalCase t, Gone gone, Map<String, Object> values, String reason,
                        String said, String suggestionId, Suggestion.Source source, Map<String, Object> carried) {
        String invalid = EvalCaseCardFields.invalid(values);
        if (invalid != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, invalid);
        }
        String question = t == null ? gone.question() : question(t);
        String note = t == null ? gone.note() : null;
        // 지금 값을 모르면 바꿀 값만 보인다.
        List<Map<String, Object>> changes = EvalCaseCardFields.editChanges(t == null ? Map.of()
                : EvalCaseCardFields.current(question, evalCrudService.readCurrent(t.getId())), values);
        if (changes.isEmpty() && t != null) {
            String same = "Eval Case #" + t.getDisplayNo() + " already has these values";
            if (suggestionId == null) {
                return ToolResponse.error(ToolResponse.NO_OP_EDIT, same + " — nothing to suggest.");
            }
            note = same + " on this branch.";
        }
        // 큐에서 세운 판정 카드(suggestionId)는 다시 큐에 넣지 않는다.
        if (state.isViaMcp() && suggestionId == null && !state.isEvalCaseApplyOnConfirm()) {
            Map<String, Object> arguments = new LinkedHashMap<>(values);
            arguments.put("evalCaseId", t.getDisplayNo());
            return target.queue(state, AgentSuggestionService.EVAL_CASE_EDIT_TOOL, question, arguments, reason, said,
                    "changed");
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applied", false);
        Map<String, Object> suggestion = new LinkedHashMap<>();
        suggestion.put("kind", "edit");
        if (suggestionId != null) {
            suggestion.put("suggestionId", suggestionId);
            suggestion.put("source", source);
            // [Apply] 는 이 대화가 선 version 에 쓴다 — 큐에서 반영하는 카드는 그 version 을 들고 간다.
            suggestion.put("versionId", t == null ? state.getVersionId() : t.getVersionId());
            suggestion.put("arguments", carried);
        } else if (state.isViaMcp()) {
            // MCP 의 확인 카드 — 받아들인 답이 이 칸으로 케이스를 질문으로 다시 찾아 지금도 바뀌는 칸만 쓴다.
            suggestion.put("arguments", values);
        }
        if (t != null) {
            suggestion.put("caseId", t.getId());
            suggestion.put("evalCaseId", t.getDisplayNo());
        }
        suggestion.put("question", question);
        if (note != null) {
            suggestion.put("note", note);
        }
        suggestion.put("reason", reason);
        if (said != null && !said.isBlank()) {
            suggestion.put("said", said.trim());
        }
        suggestion.put("changes", changes);
        data.put("suggestion", suggestion);
        data.put("message", note != null
                ? "Nothing is changed yet. " + note + " The card shows this: [Apply] is refused while it holds, "
                        + "and the operator can dismiss the Suggestion on the card."
                : "Nothing is changed yet — the operator applies it from the card under this call. "
                        + "Wait for them to say so before measuring it with an Eval Run.");
        return ToolResponse.success(data);
    }

    private String question(EvalCase t) {
        return textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), EvalCrudService.FIELD_INPUT_QUESTION);
    }
}
