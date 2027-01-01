package com.daquv.quvi.service.suggestion;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;

import com.daquv.quvi.entity.EvalCase;
import com.daquv.quvi.entity.TextStoreEntityType;
import com.daquv.quvi.repository.EvalCaseRepository;
import com.daquv.quvi.service.TextStoreService;

/**
 * 한 version 안에서 질문으로 Eval Case 를 찾는다. 행 id 는 version 마다 다르고 displayNo 는 지우면 다시 매겨져서, 큐에 오래
 * 머문 Suggestion 이 겨눈 케이스는 질문으로만 다시 찾을 수 있다. 한 version 안에서 질문은 하나의 케이스에만 붙어야 하지만 그 규칙
 * 이전에 쌓인 중복과 두 Branch 가 따로 더한 같은 질문이 merge 로 함께 서 있을 수 있다 — 쓰는 쪽은 {@link #allByQuestion} 으로
 * 찾아 둘 이상이면 고르지 않고 거절한다.
 */
public final class EvalCaseLookup {

    private EvalCaseLookup() {}

    /** 있는지만 볼 때 쓴다 — 같은 질문이 여럿이면 id 가 가장 작은 케이스이고, 쓰는 쪽은 이것을 쓰지 않는다. */
    public static Optional<EvalCase> byQuestion(EvalCaseRepository evalCaseRepository, TextStoreService textStoreService,
                                               Long versionId, String question) {
        return allByQuestion(evalCaseRepository, textStoreService, versionId, question).stream().findFirst();
    }

    /** id 오름차순. */
    public static List<EvalCase> allByQuestion(EvalCaseRepository evalCaseRepository, TextStoreService textStoreService,
                                               Long versionId, String question) {
        if (versionId == null || question == null) return List.of();
        List<EvalCase> cases = evalCaseRepository.findByVersionIdOrderByIdAsc(versionId);
        if (cases.isEmpty()) return List.of();
        Map<String, String> questions = textStoreService.readBatch(TextStoreEntityType.EVAL_CASE,
                cases.stream().map(c -> String.valueOf(c.getId())).toList(), "inputQuestion");
        String wanted = question.trim();
        return cases.stream()
                .filter(c -> {
                    String q = questions.get(String.valueOf(c.getId()));
                    return q != null && q.trim().equals(wanted);
                })
                .toList();
    }

    /** "#3, #7" — 사람이 정리할 케이스를 가리키는 번호들. */
    public static String displayNos(List<EvalCase> cases) {
        return cases.stream().map(c -> "#" + c.getDisplayNo()).collect(Collectors.joining(", "));
    }
}
