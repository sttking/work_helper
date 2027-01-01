package com.daquv.quvi.service.sl.retrieval;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

/**
 * 검색 한 번이 무엇을 남겼나 — trace 의 재료. score 는 싣지 않는다: 확정은 LLM 이 하고 점수에는 눈금이 없다.
 * 잘려 나간 후보의 순위도 싣지 않는다 — 같은 질의·Version·K·범위면 다시 계산해 같은 순위가 나온다.
 *
 * @param candidates 검색 대상의 수. Semantic Table 은 corpus 전체, Expression 은 범위를 거친 뒤의 수
 * @param ranked     좁혔으면 남긴 것을 순위 순으로(Semantic Table 은 seed 만). 좁히지 않았으면 빈 목록 — 후보 전부가 실렸다
 * @param ranks      {@code ranked} 의 원소마다 검색 순위(1부터). null 이면 자리 순서가 곧 순위다. Semantic Table 은 앞
 *                   seed 의 이웃으로 이미 들어온 것이 순위 하나를 차지해 자리와 순위가 어긋나므로 따로 넘긴다 — 다시
 *                   계산해 나오는 것도, 분석 근거가 보이는 것도 검색 순위다
 * @param neighborOf Semantic Table 만 — join 이웃이라 함께 들어온 semantic table → 그를 데려온 seed
 * @param scope      Expression 만 — 후보를 이 Semantic Table 들의 Expression 으로 좁혔다. 다시 계산할 때 같은 범위를
 *                   줘야 같은 순위가 나온다. 비었으면 범위를 걸지 않았다
 * @param unscoped   Expression 만 — scope 중 범위 해석이 실패해 판정 없이 통과시킨 묶음의 Semantic Table. 다시 계산할 때
 *                   이 묶음에 범위를 걸면 그때와 다른 후보를 매긴다
 * @param decision   Expression 만 — Expression Linking 의 판정. {@code backend} 가 HEAD·PROVIDER 면 판정이 고른 것이고(head·
 *                   Threshold·후보마다 확률), {@code ranked} 는 그 선택이라 같은 질의로 다시 계산해도 나오지 않는다. LEXICAL 이면 판정하지
 *                   못하고 lexical 로 돌아간 까닭({@code reason})이고 {@code ranked} 는 lexical 의 것이다. node 가 꺼졌거나 판정 방식이
 *                   생성이면 null
 */
public record RetrievalOutcome(int topK, int candidates, List<String> ranked, List<Integer> ranks,
        Map<String, String> neighborOf, List<String> scope, List<String> unscoped, Map<String, Object> decision) {

    public RetrievalOutcome(int topK, int candidates, List<String> ranked, Map<String, String> neighborOf,
                            List<String> scope, List<String> unscoped) {
        this(topK, candidates, ranked, null, neighborOf, scope, unscoped, null);
    }

    public RetrievalOutcome(int topK, int candidates, List<String> ranked, Map<String, String> neighborOf,
                            List<String> scope, List<String> unscoped, Map<String, Object> decision) {
        this(topK, candidates, ranked, null, neighborOf, scope, unscoped, decision);
    }

    public RetrievalOutcome {
        ranked = ranked == null ? List.of() : List.copyOf(ranked);
        if (ranks == null) {
            ranks = IntStream.rangeClosed(1, ranked.size()).boxed().toList();
        } else if (ranks.size() != ranked.size()) {
            throw new IllegalArgumentException("ranks " + ranks.size() + " != ranked " + ranked.size());
        } else {
            ranks = List.copyOf(ranks);
        }
        // 순서를 지킨다 — 화면이 seed 순서대로 이웃을 붙인다.
        neighborOf = neighborOf == null ? Map.of() : Collections.unmodifiableMap(new LinkedHashMap<>(neighborOf));
        scope = scope == null ? List.of() : List.copyOf(scope);
        unscoped = unscoped == null ? List.of() : List.copyOf(unscoped);
        decision = decision == null ? null : Collections.unmodifiableMap(new LinkedHashMap<>(decision));
    }

    public boolean narrowed() {
        return !ranked.isEmpty();
    }
}
