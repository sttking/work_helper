package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever.Entry;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever.WeightedStrategy;
import com.daquv.quvi.service.sl.similarity.NgramJaccardStrategy;
import com.daquv.quvi.service.sl.similarity.SimilarityStrategy;
import com.daquv.quvi.service.sl.similarity.TokenSetJaccardStrategy;

/**
 * Purpose: invariant — 미리 뽑아 둔 후보 재료로 되살린 top-K 는 retriever 가 직접 채점한 top-K 와
 * 같아야 한다. weight 탐색이 재료 경로로만 돌기 때문에, 두 경로가 갈리면 튜닝이 고른 최적점이
 * 운영에서 재현되지 않는다 — 그런데 recall 숫자는 그럴듯하게 나와서 조용히 틀린다.
 *
 * <p>동점 규칙까지 같아야 한다는 것도 여기서 잠근다. top-K 경계는 동점이 흔하고(문서가 짧을수록
 * 더), 규칙이 갈리면 경계 하나가 뒤바뀌어 recall 이 미세하게 달라진다.
 *
 * Rule: SLR-C2
 */
class CandidateFeaturesTest {

    private static final List<Entry> ENTRIES = List.of(
            new Entry(1L, "외화 송금 수수료 계산", "sum(fee)"),
            new Entry(2L, "주식 거래 수수료 합계", "sum(stock_fee)"),
            new Entry(3L, "고객 계좌 정보 조회", "count(acct)"),
            new Entry(4L, "외화 환율 변환 금액", "amt * rate"),
            new Entry(5L, "예금 잔액 조회", "sum(bal)"),
            new Entry(6L, "외화 예금 수수료 환급", "sum(refund)"));

    private static ExpressionRetriever retriever(double bm25W, double pairwiseW,
                                                 double tokenW, double ngramW) {
        return new ExpressionRetriever(ENTRIES,
                List.of(new WeightedStrategy(new TokenSetJaccardStrategy(), tokenW),
                        new WeightedStrategy(new NgramJaccardStrategy(), ngramW)),
                bm25W, pairwiseW);
    }

    private static Set<Long> directTopK(ExpressionRetriever r, String query, int k) {
        return r.searchTopN(query, k).stream()
                .map(ExpressionRetriever.SearchResult::expressionId)
                .collect(Collectors.toSet());
    }

    @Test
    @DisplayName("재료로 되살린 top-K 가 직접 채점한 top-K 와 같다 — 여러 가중치 조합에서")
    void featureTopKMatchesDirectScoring() {
        // 재료는 가중치와 무관하므로 어떤 retriever 로 뽑아도 같다 — 일부러 탐색 조합과 다른
        // 가중치로 뽑아서 그 독립성까지 함께 확인한다.
        CandidateFeatures features = retriever(1.0, 1.0, 1.0, 1.0).features("외화 수수료", 3);

        double[][] combos = {
                {1.0, 0.5, 0.5, 0.5}, {0.0, 1.0, 1.0, 0.0}, {2.0, 0.0, 0.0, 0.0},
                {0.3, 1.7, 0.05, 2.0}, {1.0, 1.0, 0.0, 0.0}, {0.0, 0.0, 0.0, 0.0},
        };
        for (double[] w : combos) {
            Set<Long> viaFeatures = features.topK(w[0], w[1], new double[]{w[2], w[3]}, 3);
            Set<Long> viaRetriever = directTopK(retriever(w[0], w[1], w[2], w[3]), "외화 수수료", 3);
            assertThat(viaFeatures)
                    .as("weights bm25=%s pairwise=%s token=%s ngram=%s", w[0], w[1], w[2], w[3])
                    .isEqualTo(viaRetriever);
        }
    }

    @Test
    @DisplayName("모든 가중치가 0이면 전부 동점 — 두 경로가 같은 후보를 고른다")
    void allZeroWeightsTieBreakIdentically() {
        // 동점 규칙이 갈리는지 보는 가장 센 입력. 점수가 전부 0이라 순서만이 답을 정한다.
        CandidateFeatures features = retriever(1.0, 1.0, 1.0, 1.0).features("외화 수수료", 2);
        assertThat(features.topK(0.0, 0.0, new double[]{0.0, 0.0}, 2))
                .isEqualTo(directTopK(retriever(0.0, 0.0, 0.0, 0.0), "외화 수수료", 2));
    }

    @Test
    @DisplayName("근소한 차이도 운영과 같은 쪽이 이긴다 — 점수를 bit 단위로 같은 순서로 계산한다")
    void nearTieResolvesLikeRuntimeScoring() {
        // pairwiseW=0.6, strategy weight=[0.6, 0.4] 에서 운영 순서 pairwiseW·(Σ sw·pw) 로는
        // A=0.24 > B=0.23999999999999996 인데, pairwiseW 를 항마다 곱해 더하면 둘 다 0.24 로 동점이 되어
        // 앞선 B 가 이긴다. 수학적으로 같은 식이라도 계산 순서가 다르면 K 경계가 뒤집힌다.
        List<Entry> entries = List.of(
                new Entry(1L, "외화 B", "b"),
                new Entry(2L, "외화 A", "a"));
        ExpressionRetriever r = new ExpressionRetriever(entries,
                List.of(new WeightedStrategy(fixed(Map.of("외화 A", 0.5, "외화 B", 0.2)), 0.6),
                        new WeightedStrategy(fixed(Map.of("외화 A", 0.25, "외화 B", 0.7)), 0.4)),
                0.0, 0.6);

        Set<Long> viaRetriever = directTopK(r, "외화", 1);
        assertThat(viaRetriever).containsExactly(2L);
        assertThat(r.features("외화", 1).topK(0.0, 0.6, new double[]{0.6, 0.4}, 1))
                .isEqualTo(viaRetriever);
    }

    private static SimilarityStrategy fixed(Map<String, Double> byDescription) {
        return new SimilarityStrategy() {
            @Override
            public double calculate(String query, String description) {
                return byDescription.getOrDefault(description, 0.0);
            }

            @Override
            public String name() {
                return "fixed";
            }
        };
    }

    @Test
    @DisplayName("후보가 top-K 이하로 적으면 전체 entry 로 넓히는 규칙도 재료 쪽에 그대로 있다")
    void candidateExpansionRuleIsShared() {
        // "외화" 는 3개 entry 에만 걸리는데 K=6 이라 전체로 확장돼야 한다.
        CandidateFeatures features = retriever(1.0, 1.0, 1.0, 1.0).features("외화", 6);
        assertThat(features.ids()).hasSize(ENTRIES.size());
    }

    @Test
    @DisplayName("질문 토큰이 없으면 빈 재료 — strategy 개수는 유지된다")
    void blankQueryYieldsEmptyFeatures() {
        CandidateFeatures features = retriever(1.0, 1.0, 1.0, 1.0).features("!!!", 3);
        assertThat(features.ids()).isEmpty();
        // 재료는 [strategy][candidate] 라 행이 strategy 축이다 — 후보가 0 이어도 행은 남아야
        // 가중치 배열과 길이가 맞는다.
        assertThat(features.pairwise()).hasDimensions(2, 0);
        assertThat(features.topK(1.0, 1.0, new double[]{1.0, 1.0}, 3)).isEmpty();
    }
}
