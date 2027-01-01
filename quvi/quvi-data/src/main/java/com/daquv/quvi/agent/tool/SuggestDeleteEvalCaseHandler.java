package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.tool.dto.SuggestDeleteEvalCaseArgs;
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
 * SuggestDeleteEvalCase — Eval Case 를 지우자고 <b>제안만</b> 한다. 아무것도 지우지 않는다. 지우는 것은 카드의
 * [Apply] 를 누른 사람이다(근거는 {@link SuggestEditEvalCaseHandler} 와 같다 — 기준을 줄이는 것도 기준을 고치는 것이다).
 *
 * <p>카드는 케이스를 displayNo 가 아니라 내부 id 로 든다 — 지우면 번호가 다시 매겨져, 대기 중인 다른 카드의 번호가
 * 엉뚱한 케이스를 가리킨다. 큐의 Suggestion 은 그 id 도 Branch 마다 달라서 질문으로 든다.
 */
public class SuggestDeleteEvalCaseHandler extends AbstractToolHandler<ToolState, SuggestDeleteEvalCaseArgs> {

    private final TextStoreService textStoreService;
    private final EvalCaseTarget target;

    /** @param suggestionService null 이면 MCP 로 온 제안을 받지 못한다(NOT_CONFIGURED) — 콘솔 카드는 그대로 선다 */
    public SuggestDeleteEvalCaseHandler(SettingService settingService, EvalCaseRepository evalCaseRepository,
                                        TextStoreService textStoreService,
                                        EvalCaseVersionService evalCaseVersionService,
                                        AgentSuggestionService suggestionService) {
        super(SuggestDeleteEvalCaseArgs.class);
        this.textStoreService = textStoreService;
        this.target = new EvalCaseTarget(settingService, evalCaseRepository, textStoreService, evalCaseVersionService,
                suggestionService);
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.SUGGEST_DELETE_EVAL_CASE.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, SuggestDeleteEvalCaseArgs args) {
        List<Integer> evalCaseIds = args == null || args.evalCaseIds() == null ? List.of()
                : args.evalCaseIds().stream().filter(Objects::nonNull).distinct().toList();
        if (evalCaseIds.isEmpty()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "evalCaseIds is required — the displayNo of each case from ReadEval view status");
        }
        if (args.reason() == null || args.reason().isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "reason is required — the operator decides on it");
        }
        if (evalCaseIds.size() == 1) {
            EvalCaseTarget.Found found = target.byDisplayNo(state, evalCaseIds.get(0));
            if (found.error() != null) {
                return found.error();
            }
            return card(state, found.evalCase(), args.reason(), args.said(), null, null, null);
        }
        EvalCaseTarget.FoundAll found = target.byDisplayNos(state, evalCaseIds);
        if (found.error() != null) {
            return found.error();
        }
        if (state.isViaMcp() && !state.isEvalCaseApplyOnConfirm()) {
            return queueAll(state, found.evalCases(), args.reason(), args.said());
        }
        return cardAll(found.evalCases(), args.reason(), args.said());
    }

    // 여러 건의 카드 — [Apply] 하나가 모두를 한 번에 지운다(한 건이라도 거절되면 아무것도 지우지 않는다). 케이스마다 내부 id 로 든다.
    private String cardAll(List<EvalCase> cases, String reason, String said) {
        List<Map<String, Object>> held = new ArrayList<>();
        List<Map<String, Object>> changes = new ArrayList<>();
        for (EvalCase t : cases) {
            String question = read(t, EvalCrudService.FIELD_INPUT_QUESTION);
            Map<String, Object> one = new LinkedHashMap<>();
            one.put("caseId", t.getId());
            one.put("evalCaseId", t.getDisplayNo());
            one.put("question", question);
            held.add(one);
            changes.add(removed("question", "Question #" + t.getDisplayNo(), question));
            changes.add(removed("goldSql", "Gold SQL #" + t.getDisplayNo(), read(t, EvalCrudService.FIELD_GOLD_SQL)));
        }
        Map<String, Object> suggestion = new LinkedHashMap<>();
        suggestion.put("kind", "delete");
        suggestion.put("evalCaseIds", cases.stream().map(EvalCase::getDisplayNo).toList());
        suggestion.put("cases", held);
        suggestion.put("reason", reason);
        if (said != null && !said.isBlank()) {
            suggestion.put("said", said.trim());
        }
        suggestion.put("changes", changes);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applied", false);
        data.put("suggestion", suggestion);
        data.put("message", "Nothing is deleted yet — the operator deletes all " + cases.size()
                + " cases at once from the card under this call.");
        return ToolResponse.success(data);
    }

    // MCP 는 케이스마다 Suggestion 하나를 큐에 남긴다 — 큐의 Suggestion 은 한 케이스를 질문으로 다시 찾는 단위다. 큐가 거절한
    // 케이스(같은 Suggestion 이 이미 기다린다 등)는 남긴 것과 따로 그 까닭을 싣는다.
    private String queueAll(ToolState state, List<EvalCase> cases, String reason, String said) {
        if (!target.hasQueue()) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "Suggestions are not available here.");
        }
        List<String> ids = new ArrayList<>();
        List<Map<String, Object>> refused = new ArrayList<>();
        for (EvalCase t : cases) {
            String question = read(t, EvalCrudService.FIELD_INPUT_QUESTION);
            try {
                ids.add(target.queued(state, AgentSuggestionService.EVAL_CASE_DELETE_TOOL, question,
                        caseAsSuggested(t, read(t, EvalCrudService.FIELD_GOLD_SQL)), reason, said).id());
            } catch (AgentSuggestionService.Refused e) {
                Map<String, Object> r = new LinkedHashMap<>();
                r.put("evalCaseId", t.getDisplayNo());
                r.put("reason", e.getMessage());
                refused.add(r);
            }
        }
        if (ids.isEmpty()) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "Nothing was suggested: "
                    + refused.stream().map(r -> "#" + r.get("evalCaseId") + " — " + r.get("reason")).toList());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applied", false);
        data.put("ids", ids);
        if (!refused.isEmpty()) {
            data.put("refused", refused);
        }
        data.put("message", "Nothing was deleted. " + ids.size() + " Suggestions, one per case, wait in the "
                + "operator's Suggestion queue — a person applies them there, and each finds its case again by its "
                + "question. Do not say the cases were deleted.");
        return ToolResponse.success(data);
    }

    /**
     * 큐의 Suggestion 으로 세우는 판정 카드. 케이스는 제안 당시의 질문으로 이 대화가 선 version 에서 다시 찾는다. 케이스가 없어도
     * 카드는 서고 — 제안 당시의 질문과 Gold SQL 을 보인다 — 그 까닭은 {@code note} 로 실린다.
     */
    String reviewCard(ToolState state, Map<String, Object> arguments, String reason, String said,
                      String suggestionId, Suggestion.Source source) {
        EvalCaseTarget.Found found = target.byQuestion(state, arguments);
        if (found.error() != null) {
            return found.error();
        }
        Map<String, Object> carried = new LinkedHashMap<>(arguments);
        carried.remove("confirm");
        if (found.gone() != null) {
            return goneCard(state, arguments, found.gone(), reason, said, suggestionId, source, carried);
        }
        return card(state, found.evalCase(), reason, said, suggestionId, source, carried);
    }

    // carried: 큐의 판정 카드가 [Apply] 에 그대로 실어 보낼 인자 — 카드에 보인 것이 곧 실행되는 것이다.
    private String card(ToolState state, EvalCase t, String reason, String said, String suggestionId,
                        Suggestion.Source source, Map<String, Object> carried) {
        String question = read(t, EvalCrudService.FIELD_INPUT_QUESTION);
        String goldSql = read(t, EvalCrudService.FIELD_GOLD_SQL);
        // 큐에 남기는 쪽은 MCP 뿐이고 큐에서 세운 판정 카드(suggestionId)는 다시 큐에 넣지 않는다.
        if (state.isViaMcp() && suggestionId == null && !state.isEvalCaseApplyOnConfirm()) {
            return queue(state, t, question, goldSql, reason, said);
        }
        List<Map<String, Object>> changes = new ArrayList<>();
        changes.add(removed("question", "Question", question));
        changes.add(removed("goldSql", "Gold SQL", goldSql));

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applied", false);
        Map<String, Object> suggestion = new LinkedHashMap<>();
        suggestion.put("kind", "delete");
        if (suggestionId != null) {
            suggestion.put("suggestionId", suggestionId);
            suggestion.put("source", source);
            // [Apply] 는 이 대화가 선 version 에 쓴다 — 큐에서 반영하는 카드는 그 version 을 들고 간다.
            suggestion.put("versionId", t.getVersionId());
            suggestion.put("arguments", carried);
        }
        suggestion.put("caseId", t.getId());
        suggestion.put("evalCaseId", t.getDisplayNo());
        suggestion.put("question", question);
        suggestion.put("reason", reason);
        if (said != null && !said.isBlank()) {
            suggestion.put("said", said.trim());
        }
        suggestion.put("changes", changes);
        data.put("suggestion", suggestion);
        data.put("message", "Nothing is deleted yet — the operator applies it from the card under this call.");
        return ToolResponse.success(data);
    }

    private String goneCard(ToolState state, Map<String, Object> arguments, String note, String reason,
                            String said, String suggestionId, Suggestion.Source source, Map<String, Object> carried) {
        Object question = arguments.get(AgentSuggestionService.CASE_QUESTION);
        Map<String, Object> suggestion = new LinkedHashMap<>();
        suggestion.put("kind", "delete");
        suggestion.put("suggestionId", suggestionId);
        suggestion.put("source", source);
        suggestion.put("versionId", state.getVersionId());
        suggestion.put("arguments", carried);
        suggestion.put("question", question);
        suggestion.put("note", note);
        suggestion.put("reason", reason);
        if (said != null && !said.isBlank()) {
            suggestion.put("said", said.trim());
        }
        suggestion.put("changes", List.of(removed("question", "Question", question),
                removed("goldSql", "Gold SQL", arguments.get("caseGoldSql"))));
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applied", false);
        data.put("suggestion", suggestion);
        data.put("message", "Nothing is deleted. " + note + " The card shows this: [Apply] is refused while it "
                + "holds, and the operator can dismiss the Suggestion on the card.");
        return ToolResponse.success(data);
    }

    // 지우면 번호가 바뀌어 나중에 무엇을 지우자던 것인지 알 수 없으므로 지울 케이스의 질문과 Gold SQL 을 제안 당시 모습으로
    // 함께 남긴다.
    private String queue(ToolState state, EvalCase t, String question, String goldSql, String reason,
                         String said) {
        return target.queue(state, AgentSuggestionService.EVAL_CASE_DELETE_TOOL, question, caseAsSuggested(t, goldSql),
                reason, said, "deleted");
    }

    private static Map<String, Object> caseAsSuggested(EvalCase t, String goldSql) {
        Map<String, Object> arguments = new LinkedHashMap<>();
        arguments.put("evalCaseId", t.getDisplayNo());
        arguments.put("caseGoldSql", goldSql);
        return arguments;
    }

    private String read(EvalCase t, String field) {
        return textStoreService.read(TextStoreEntityType.EVAL_CASE, String.valueOf(t.getId()), field);
    }

    private static Map<String, Object> removed(String field, String label, Object current) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("field", field);
        c.put("label", label);
        c.put("current", current);
        c.put("suggested", null);
        return c;
    }
}
