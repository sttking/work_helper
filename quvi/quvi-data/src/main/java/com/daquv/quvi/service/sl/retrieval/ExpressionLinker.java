package com.daquv.quvi.service.sl.retrieval;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;

import com.daquv.quvi.service.decision.DecisionConversation;

/**
 * 범위를 거친 Expression 가운데 질문에 필요한 것을 고르는 판정 — 켜진 Expression Linking 이다. 고르면 고정 개수(top-K) 없이 고른 것만
 * 싣고, 고르지 못하면 lexical 검색이 고른다.
 */
@FunctionalInterface
public interface ExpressionLinker {

    /**
     * @param decision trace 에 남길 판정 — 다시 계산할 수 없는 것(head·확률·Threshold)이라 그대로 남긴다
     */
    record Linked(List<String> exprs, Map<String, Object> decision) {
    }

    /**
     * 계약: 던지지 않는다.
     *
     * @param candidates   범위를 거친 Expression — 각 map 의 {@code name}·{@code expr}
     * @param conversation 이 turn 의 Expression Linking 대화. null 이면 앞 turn 없이 판정한다
     * @param fellBack     null 허용. 판정 방식이 Decision Head·Provider Decision 인데 판정하지 못했으면 빈 값을 돌려주기 전에 그
     *                     까닭({@code backend}=LEXICAL·{@code reason}, trace 에 남길 것)을 받는다
     * @return 고른 Expression 의 {@code expr}, 판정하지 못했으면 빈 값
     */
    Optional<Linked> link(Long universeId, String workflowId, String query, List<Map<String, Object>> candidates,
                          DecisionConversation conversation, Consumer<Map<String, Object>> fellBack);
}
