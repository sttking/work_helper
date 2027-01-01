package com.daquv.quvi.service.sl.retrieval;

import java.util.Set;

/**
 * Retrieval eval gold case — 자연어 질문과 그 질문에 대해 retriever 가 top-K 안에
 * 가져와야 하는 expected ID 집합. expression/semantic table 양쪽 domain 에서 동일 shape 으로 쓰임
 * (ID 의미는 domain 에 따라 expressionId 또는 tableId).
 *
 * @param evalCaseId 이 질문이 나온 EvalCase. {@code null} 이면 held-out 평가에서 제외된다 —
 *        corpus 에서 뺄 질문을 특정할 수 없어 그 case 만 전체 corpus 로 채점된다.
 */
public record GoldCase(Long evalCaseId, String query, Set<Long> expectedIds) {
    public GoldCase {
        expectedIds = expectedIds == null ? Set.of() : Set.copyOf(expectedIds);
    }

    public GoldCase(String query, Set<Long> expectedIds) {
        this(null, query, expectedIds);
    }
}
