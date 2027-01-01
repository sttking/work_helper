package com.daquv.quvi.service.sl.retrieval;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * gold case 별 {@link CandidateFeatures} 모음 — weight 탐색이 채점하는 대상.
 *
 * <p>탐색은 <b>가중치만</b> 바꾸고 재료는 그대로이므로, 재료를 여기 한 번 담아 두고 평가마다
 * {@link #topKFn} 으로 갈아입힌다. 이걸 안 하면 평가 1회마다 case 수 × 후보 수만큼 유사도
 * (n-gram/토큰 집합 생성 + 교집합)를 다시 계산한다.
 *
 * <p>strategy 가중치의 순서 계약: {@code strategyKeys} 는 재료를 만든 retriever 의 strategy
 * 목록과 <b>같은 순서</b>여야 한다. 어긋나면 token-set 가중치가 n-gram 재료에 곱해지는데, 결과가
 * 그럴듯한 숫자로 나와 조용히 틀린다.
 */
final class FeaturePlane {

    private final Map<GoldCase, CandidateFeatures> byCase;
    private final List<String> strategyKeys;

    private FeaturePlane(Map<GoldCase, CandidateFeatures> byCase, List<String> strategyKeys) {
        this.byCase = byCase;
        this.strategyKeys = strategyKeys;
    }

    /**
     * case 마다 corpus 가 다른 expression domain 용 — case 별 retriever 를 호출자가 만들어 준다.
     *
     * <p>{@code retrieverForCase} 가 돌려준 retriever 는 재료를 뽑고 나면 <b>버린다</b>. case 수만큼
     * 인덱스를 동시에 들고 있으면 (BM25 통계 + 문서별 tf map) heap 이 case 수에 비례해 부푼다.
     */
    static FeaturePlane build(List<GoldCase> cases,
                              int topK,
                              Function<GoldCase, ExpressionRetriever> retrieverForCase,
                              List<String> strategyKeys) {
        Map<GoldCase, CandidateFeatures> byCase = new HashMap<>(cases.size() * 2);
        for (GoldCase c : cases) {
            ExpressionRetriever r = retrieverForCase.apply(c);
            byCase.put(c, r.features(c.query(), topK));
        }
        return new FeaturePlane(byCase, strategyKeys);
    }

    /** corpus 가 case 와 무관한 semantic table domain 용 — retriever 하나로 전 case 재료를 뽑는다. */
    static FeaturePlane forTable(List<GoldCase> cases, int topK, TableRetriever retriever,
                                 List<String> strategyKeys) {
        Map<GoldCase, CandidateFeatures> byCase = new HashMap<>(cases.size() * 2);
        for (GoldCase c : cases) {
            byCase.put(c, retriever.features(c.query(), topK));
        }
        return new FeaturePlane(byCase, strategyKeys);
    }

    /**
     * 이 가중치로 채점하는 top-K 함수. 재료는 공유하고 가중치만 읽어 간다 — 반환된 함수는 상태가
     * 없어 case 를 병렬로 채점해도 안전하다.
     */
    RetrievalEvaluator.TopKFn topKFn(Map<String, Double> weights) {
        double bm25Weight = weights.get(RetrievalConfigKeys.WEIGHT_BM25);
        double pairwiseWeight = weights.get(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM);
        double[] strategyWeights = new double[strategyKeys.size()];
        for (int i = 0; i < strategyWeights.length; i++) {
            strategyWeights[i] = weights.get(strategyKeys.get(i));
        }
        return (c, k) -> {
            CandidateFeatures f = byCase.get(c);
            // 재료가 없는 case 는 채점 대상이 아니었다는 뜻 — 빈 top-K 는 "하나도 못 맞혔다" 로
            // 집계되어 recall 을 낮춘다. build 에 넘긴 cases 와 채점하는 cases 가 같아야 한다.
            return f == null ? Set.of() : f.topK(bm25Weight, pairwiseWeight, strategyWeights, k);
        };
    }
}
