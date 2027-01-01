package com.daquv.quvi.agent.tool;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.daquv.quvi.service.tool.ToolResponse;
import com.daquv.quvi.dto.suggestion.Suggestion;
import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.TextStoreService;
import com.daquv.quvi.service.suggestion.AgentSuggestionService;
import com.daquv.quvi.service.suggestion.EvalCaseLookup;
import com.daquv.quvi.service.eval.EvalCaseVersionService;

/**
 * 기존 Eval Case 를 겨누는 Suggestion 도구(고치기·지우기)가 케이스를 찾고 MCP 제안을 큐에 남기는 길. 케이스는 이 대화가 선
 * version 에서 찾는다(없으면 active main) — 같은 번호·질문이 version 마다 다른 케이스일 수 있다.
 */
final class EvalCaseTarget {

    /**
     * 셋 중 하나만 null 이 아니다 — {@code error} 는 도구가 그대로 돌려줄 응답, {@code gone} 은 질문으로 케이스를 짚지 못할 때
     * (이 version 에 없거나 같은 질문이 여럿이다) 판정 카드에 보일 까닭이다.
     */
    record Found(EvalCase evalCase, String error, String gone) {
        private static Found of(EvalCase evalCase) {
            return new Found(evalCase, null, null);
        }

        private static Found failed(String error) {
            return new Found(null, error, null);
        }

        private static Found gone(String note) {
            return new Found(null, null, note);
        }
    }

    private final SettingService settingService;
    private final EvalCaseRepository evalCaseRepository;
    private final TextStoreService textStoreService;
    private final EvalCaseVersionService evalCaseVersionService;
    private final AgentSuggestionService suggestionService;

    EvalCaseTarget(SettingService settingService, EvalCaseRepository evalCaseRepository,
                   TextStoreService textStoreService, EvalCaseVersionService evalCaseVersionService,
                   AgentSuggestionService suggestionService) {
        this.settingService = settingService;
        this.evalCaseRepository = evalCaseRepository;
        this.textStoreService = textStoreService;
        this.evalCaseVersionService = evalCaseVersionService;
        this.suggestionService = suggestionService;
    }

    Found byDisplayNo(ToolState state, Integer evalCaseId) {
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return Found.failed(UniverseScope.notConfigured(state));
        }
        Long caseVersionId = evalCaseVersionService.readVersion(state.getVersionId(), universeId);
        Optional<EvalCase> found = caseVersionId == null ? Optional.empty()
                : evalCaseRepository.findByVersionIdAndDisplayNo(caseVersionId, evalCaseId);
        return found.map(Found::of).orElseGet(() -> Found.failed(ToolResponse.error(ToolResponse.INVALID_ARGUMENT,
                "No Eval Case #" + evalCaseId + " in this Universe.")));
    }

    /** 여러 번호 — 하나라도 이 version 에 없으면 아무것도 짚지 않고, 없는 번호를 모두 들어 거절한다. */
    record FoundAll(List<EvalCase> evalCases, String error) {}

    FoundAll byDisplayNos(ToolState state, List<Integer> evalCaseIds) {
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return new FoundAll(null, UniverseScope.notConfigured(state));
        }
        Long caseVersionId = evalCaseVersionService.readVersion(state.getVersionId(), universeId);
        List<EvalCase> found = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (Integer evalCaseId : evalCaseIds) {
            Optional<EvalCase> t = caseVersionId == null ? Optional.empty()
                    : evalCaseRepository.findByVersionIdAndDisplayNo(caseVersionId, evalCaseId);
            t.ifPresentOrElse(found::add, () -> missing.add("#" + evalCaseId));
        }
        if (!missing.isEmpty()) {
            return new FoundAll(null, ToolResponse.error(ToolResponse.INVALID_ARGUMENT, "No Eval Case "
                    + String.join(", ", missing) + " in this Universe, so nothing was suggested. Read the numbers "
                    + "again with ReadEval view status."));
        }
        return new FoundAll(found, null);
    }

    // 큐의 Suggestion 은 번호가 아니라 제안 당시의 질문으로 케이스를 다시 찾는다 — 지우면 번호가 다시 매겨진다.
    // 못 찾아도 거절하지 않는다: 판정 카드는 서고, [Apply] 가 같은 까닭으로 거절되며 [Dismiss] 가 남는다.
    Found byQuestion(ToolState state, Map<String, Object> arguments) {
        Long universeId = UniverseScope.universeIdOf(state, settingService);
        if (universeId == null) {
            return Found.failed(UniverseScope.notConfigured(state));
        }
        Long caseVersionId = evalCaseVersionService.readVersion(state.getVersionId(), universeId);
        Object asked = arguments.get(AgentSuggestionService.CASE_QUESTION);
        List<EvalCase> same = asked == null ? List.of()
                : EvalCaseLookup.allByQuestion(evalCaseRepository, textStoreService, caseVersionId, asked.toString());
        if (same.size() > 1) {
            return Found.gone("Eval Cases " + EvalCaseLookup.displayNos(same) + " on this branch all have the question \""
                    + asked + "\" — it cannot be told which one is meant. Keep one of them, then apply again.");
        }
        return same.stream().findFirst().map(Found::of).orElseGet(() -> Found.gone("No Eval Case with the question \""
                + asked + "\" on this branch — it may already be deleted or reworded."));
    }

    // MCP 쪽에는 [Apply] 를 누를 사람이 없다 — 새 케이스 제안과 같은 큐에 남겨 운영자가 Suggestions 화면에서 판정한다.
    // verb: 응답 문장에 들어가는 과거분사("changed", "deleted").
    String queue(ToolState state, String toolName, String question, Map<String, Object> arguments,
                 String reason, String said, String verb) {
        if (suggestionService == null) {
            return ToolResponse.error(ToolResponse.NOT_CONFIGURED, "Suggestions are not available here.");
        }
        try {
            Suggestion s = queued(state, toolName, question, arguments, reason, said);
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("applied", false);
            data.put("id", s.id());
            data.put("message", "Nothing was " + verb + ". The Suggestion waits in the operator's Suggestion queue — "
                    + "a person applies it there, and it finds the case again by its question. Do not say the case was "
                    + verb + ".");
            return ToolResponse.success(data);
        } catch (AgentSuggestionService.Refused e) {
            return ToolResponse.error(ToolResponse.INVALID_ARGUMENT, e.getMessage());
        }
    }

    /** 큐에 Suggestion 하나를 남긴다. 큐가 없으면 부르지 않는다 — {@link #queue} 가 먼저 거절한다. */
    Suggestion queued(ToolState state, String toolName, String question, Map<String, Object> arguments,
                      String reason, String said) {
        return suggestionService.suggestEvalCaseChange(Suggestion.Source.MCP,
                AgentSuggestionService.mcpWorkflowId(state.getMcpSessionId()), state.getUserId(),
                toolName, question, arguments, reason, said);
    }

    boolean hasQueue() {
        return suggestionService != null;
    }
}
