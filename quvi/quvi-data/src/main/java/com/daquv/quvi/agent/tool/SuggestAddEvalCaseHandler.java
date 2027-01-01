package com.daquv.quvi.agent.tool;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.service.tool.AbstractToolHandler;
import com.daquv.quvi.service.tool.ToolName;
import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.service.suggestion.NewItemIdentity;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.eval.EvalCaseVersionService;

/**
 * SuggestAddEvalCase 의 운영자 agent 쪽 — 새 Eval Case 를 <b>제안만</b> 한다. 아무것도 등록하지 않는다. 쓰기는 카드의
 * [Apply] 를 누른 사람이 한다(근거는 {@link SuggestEditEvalCaseHandler} 와 같다). 답하는 agent 가 큐에 남긴 같은 모양의
 * Suggestion 도 {@link ReviewSuggestionHandler} 가 이 카드로 세운다. MCP 로 부르면 카드를 그릴 화면이 없어 그 Suggestion 큐에
 * 남긴다.
 */
public class SuggestAddEvalCaseHandler extends AbstractToolHandler<ToolState, SuggestAddEvalCaseArgs> {

    private final SettingService settingService;
    private final NewItemIdentity newItemIdentity;
    private final EvalCaseVersionService evalCaseVersionService;
    private final AgentSuggestionService suggestionService;

    /** @param suggestionService null 이면 MCP 로 온 제안을 받지 못한다(NOT_CONFIGURED) — 콘솔 카드는 그대로 선다 */
    public SuggestAddEvalCaseHandler(SettingService settingService, NewItemIdentity newItemIdentity,
                                     EvalCaseVersionService evalCaseVersionService,
                                     AgentSuggestionService suggestionService) {
        super(SuggestAddEvalCaseArgs.class);
        this.settingService = settingService;
        this.newItemIdentity = newItemIdentity;
        this.evalCaseVersionService = evalCaseVersionService;
        this.suggestionService = suggestionService;
    }

    @Override
    public boolean canHandle(String toolName) {
        return ToolName.SUGGEST_ADD_EVAL_CASE.matches(toolName);
    }

    @Override
    protected String handle(ToolState state, String toolName, SuggestAddEvalCaseArgs args) {
        if (args == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "question, goldSql and reason are required");
        }
        return card(state, EvalCaseCardFields.values(args), args.reason(), args.said(), null, null);
    }

    /**
     * 새 케이스 카드. {@code suggestionId} 가 있으면 답하는 agent 가 남긴 Suggestion 의 판정 카드다 — [Apply] 가 그
     * Suggestion 을 반영함으로 닫고, [Dismiss] 가 선다. {@code source} 는 그 Suggestion 을 남긴 쪽이고 둘은 함께 null 이다.
     */
    String card(ToolState state, Map<String, Object> values, String reason, String said, String suggestionId,
                Suggestion.Source source) {
        String question = (String) values.get("question");
        if (question == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "question is required");
        }
        if (values.get("goldSql") == null) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "goldSql is required — the SQL that answers the question");
        }
        if (reason == null || reason.isBlank()) {
            return ToolResponse.error(ToolResponse.MISSING_ARGUMENT, "reason is required — the operator decides on it");
        }
        String invalid = EvalCaseCardFields.invalid(values);
        if (invalid != null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, invalid);
        }
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return UniverseScope.notConfigured(state);
        }
        // 큐에서 세운 판정 카드(suggestionId)는 다시 큐에 넣지 않는다. 큐에 남길 것의 같은 질문은 큐가 main 에 견준다 —
        // 여기서 MCP 세션의 Branch 에 견주면 다른 출처는 받는 Suggestion 을 MCP 만 거절한다.
        if (state.isViaMcp() && suggestionId == null && !state.isEvalCaseApplyOnConfirm()) {
            return queue(state, values, reason, said);
        }
        // 같은 질문인지는 이 대화가 선 version 의 케이스로 본다(없으면 active main) — 중복 규칙이 version 마다다.
        Long caseVersionId = evalCaseVersionService.readVersion(state.getVersionId(), universeId);
        String taken = newItemIdentity.takenOn(caseVersionId, ToolName.SUGGEST_ADD_EVAL_CASE.wire(), values);
        // 큐의 Suggestion 은 질문이 이미 있어도 판정 카드를 세운다 — [Apply] 는 같은 까닭으로 거절되고 [Dismiss] 가 남는다.
        if (taken != null && suggestionId == null) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                    taken + " Suggest an edit of that case instead (SuggestEditEvalCase).");
        }

        List<Map<String, Object>> changes = EvalCaseCardFields.addChanges(values);
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("applied", false);
        Map<String, Object> suggestion = new LinkedHashMap<>();
        suggestion.put("kind", "add");
        if (suggestionId != null) {
            suggestion.put("suggestionId", suggestionId);
            suggestion.put("source", source);
        }
        suggestion.put("universeId", universeId);
        // [Apply] 는 이 대화가 선 version 에 등록한다 — main 이면 거절된다(Eval Case 는 Branch 에서만 쓴다).
        suggestion.put("versionId", caseVersionId);
        suggestion.put("question", question);
        if (taken != null) {
            suggestion.put("note", taken);
        }
        suggestion.put("reason", reason.trim());
        if (said != null && !said.isBlank()) {
            suggestion.put("said", said.trim());
        }
        suggestion.put("changes", changes);
        // 사람이 받아들인 답이 이 칸 그대로 등록한다 — 판정 카드에 없으면 대화에서 다듬은 값 대신 큐에 저장된 값이 등록된다.
        // 큐에 없는 콘솔 카드는 화면이 카드의 칸 줄에서 짓는다.
        if (state.isViaMcp() || suggestionId != null) {
            suggestion.put("arguments", values);
        }
        data.put("suggestion", suggestion);
        data.put("message", taken != null
                ? "Nothing is added. " + taken + " The card shows this: [Apply] is refused while it holds, and the "
                        + "operator can dismiss the Suggestion on the card."
                : "Nothing is added yet — the operator applies it from the card under this call. "
                        + "Wait for them to say so before measuring it with an Eval Run.");
        return ToolResponse.success(data);
    }

    // MCP 쪽에는 [Apply] 를 누를 사람이 없다 — 답하는 agent 의 것과 같은 큐에 남겨 운영자가 Suggestions 화면에서 판정한다.
    private String queue(ToolState state, Map<String, Object> values, String reason, String said) {
        if (suggestionService == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "Suggestions are not available here.");
        }
        String sessionKey = AgentSuggestionService.mcpWorkflowId(state.getMcpSessionId());
        try {
            Suggestion s = suggestionService.suggestEvalCase(Suggestion.Source.MCP, sessionKey, state.getUserId(),
                    null, null, values, reason, said);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("applied", false);
            data.put("id", s.id());
            data.put("message", "Nothing was added. The Suggestion waits in the operator's Suggestion queue — it "
                    + "registers only when a person applies it there and its Gold SQL runs. Do not say the case was added.");
            return ToolResponse.success(data);
        } catch (AgentSuggestionService.Refused e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
    }
}
