package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.retrieval.RetrievalWeightSearch.Direction;

/**
 * Purpose: invariant — 탐색은 방향만 정규화하고 <b>저장은 정규화하지 않는다</b>. 순위가 하나도
 * 바뀌지 않은 제안이 "가중치 변경" 으로 올라오면 merge 마다 무의미한 승인 요청이 뜨고, 승인해도
 * 검색은 그대로다. 값 비교로는 이 구분이 안 되므로(같은 방향을 여러 값으로 적을 수 있다) 여기서
 * 잠근다.
 *
 * <p>격자 크기도 함께 잠근다 — 진행률 막대의 100% 지점이 이 값에서 유도된다.
 *
 * Rule: SLR-C14
 */
class RetrievalWeightSearchTest {

    private static Map<String, Double> weights(double bm25, double pairwise,
                                               double tokenSet, double ngram) {
        Map<String, Double> w = new LinkedHashMap<>();
        w.put(RetrievalConfigKeys.WEIGHT_BM25, bm25);
        w.put(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM, pairwise);
        w.put(RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD, tokenSet);
        w.put(RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD, ngram);
        return w;
    }

    @Test
    @DisplayName("크기만 다른 가중치는 같은 방향 — 순위가 같으므로 변경이 아니다")
    void scaledWeightsAreTheSameDirection() {
        // 코드 기본값과, 그것의 3배. 모든 점수가 3배가 될 뿐 top-K 는 완전히 같다.
        Direction base = RetrievalWeightSearch.directionOf(weights(1.0, 0.5, 0.5, 0.5));
        Direction scaled = RetrievalWeightSearch.directionOf(weights(3.0, 1.5, 0.5, 0.5));
        assertThat(base.sameAs(scaled)).isTrue();
    }

    @Test
    @DisplayName("이긴 방향이 현재와 같으면 현재 값이 글자 그대로 되돌아온다 — 가짜 변경 차단")
    void sameDirectionRoundTripsToTheIncumbentValues() {
        // 기본값의 방향을 정규형으로 접었다 편다. 정규형을 그대로 저장했다면
        // pairwise 0.5→1.0, token 0.5→0.25 로 3 개가 "변경" 으로 보고됐을 자리다.
        Map<String, Double> current = weights(1.0, 0.5, 0.5, 0.5);
        Direction d = RetrievalWeightSearch.directionOf(current);

        Map<String, Double> out = RetrievalWeightSearch.toWeights(d, current);

        // 변경 판정과 같은 허용오차로 본다 — 이 안에 들면 프로덕션이 "변경 없음" 으로 보고한다.
        assertThat(out).allSatisfy((key, value) ->
                assertThat(value).isCloseTo(current.get(key), within(1e-9)));
    }

    @Test
    @DisplayName("방향이 바뀌면 두 유사도 비중만 움직이고 bm25·pairwise 는 그대로 남는다")
    void changedDirectionMovesOnlyTheSimilarityShare() {
        Map<String, Double> current = weights(1.0, 0.5, 0.5, 0.5);
        // token 쪽을 두 배로 기울인 방향: 계수 (1, 0.5, 0.25) → 정규화.
        Direction d = RetrievalWeightSearch.directionOf(weights(1.0, 0.5, 1.0, 0.5));

        Map<String, Double> out = RetrievalWeightSearch.toWeights(d, current);

        assertThat(out.get(RetrievalConfigKeys.WEIGHT_BM25)).isEqualTo(1.0);
        assertThat(out.get(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM)).isEqualTo(0.5);
        assertThat(out.get(RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD)).isCloseTo(1.0, within(0.011));
        assertThat(out.get(RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD)).isCloseTo(0.5, within(0.011));
    }

    @Test
    @DisplayName("현재 표현으로 담을 수 없는 방향도 상한 안의 값으로 되돌아온다")
    void unrepresentableDirectionFallsBackWithinBounds() {
        Map<String, Double> current = weights(1.0, 0.5, 0.5, 0.5);
        // bm25 를 거의 안 쓰는 방향 — 현재 pairwise(0.5) 로는 token 이 상한을 넘어 표현 불가.
        Direction extreme = new Direction(0.025, 0.9, 0.075);

        Map<String, Double> out = RetrievalWeightSearch.toWeights(extreme, current);

        assertThat(out.values()).allSatisfy(v ->
                assertThat(v).isBetween(0.0, RetrievalWeightSearch.WEIGHT_MAX));
        // 상한에 맞추느라 방향이 뭉개지면 안 된다. 저장은 0.01 단위로 반올림되므로 완전히 같을
        // 수는 없고, 어긋남이 격자 간격의 절반보다 작으면 된다 — 그래야 저장된 값이 이웃 격자점이
        // 아니라 이긴 지점을 가리킨다.
        //
        // ⚠️ 이 반올림 어긋남은 GRID_PRECISION(0.01)에서 오므로 <b>분할 수를 올려도 안 줄어든다</b>.
        // 즉 해상도를 올릴수록 여유가 사라지고, 어느 지점에서는 "격자를 촘촘하게 해도 저장이 그
        // 차이를 못 적는" 상태가 된다 — 해상도의 실질 상한이며 대략 320 분할 근처다. 이 방향의
        // 실측 어긋남은 0.0014 이고 지금 허용치(1/40 의 절반 = 0.0125)의 1/9 이다. 여기서 깨지면
        // 분할 수가 아니라 GRID_PRECISION 을 먼저 손봐야 한다는 신호다.
        Direction restored = RetrievalWeightSearch.directionOf(out);
        double gridStep = 1.0 / RetrievalWeightSearch.SIMPLEX_STEPS;
        assertThat(restored.bm25()).isCloseTo(extreme.bm25(), within(gridStep / 2));
        assertThat(restored.tokenSet()).isCloseTo(extreme.tokenSet(), within(gridStep / 2));
        assertThat(restored.ngram()).isCloseTo(extreme.ngram(), within(gridStep / 2));
    }

    @Test
    @DisplayName("bm25 를 끈 방향도 표현된다 — 삼각형 경계가 탐색 대상에 들어 있다")
    void bm25OffDirectionIsRepresentable() {
        Map<String, Double> out = RetrievalWeightSearch.toWeights(
                new Direction(0.0, 0.5, 0.5), weights(1.0, 0.5, 0.5, 0.5));

        assertThat(out.get(RetrievalConfigKeys.WEIGHT_BM25)).isZero();
        assertThat(RetrievalWeightSearch.directionOf(out).sameAs(new Direction(0.0, 0.5, 0.5)))
                .isTrue();
    }

    @Test
    @DisplayName("모든 가중치가 0이면 방향이 없다 — 비교 기준으로 쓰면 안 되는 축퇴 상태")
    void allZeroWeightsHaveNoDirection() {
        assertThat(RetrievalWeightSearch.directionOf(weights(0, 0, 0, 0))).isNull();
    }

    /**
     * Purpose: property — 격자 크기는 진행률 상한이자 탐색 비용의 상한이다. 분할 수를 바꾸면
     * 여기서 먼저 깨져서 비용이 몇 배가 되는지 눈에 띈다.
     */
    @Test
    @DisplayName("격자는 861 점이고 모든 점이 정규화된 유효 방향이다")
    void gridIsCompleteAndNormalized() {
        List<Direction> grid = RetrievalWeightSearch.grid().stream()
                .map(RetrievalWeightSearch.GridPoint::direction).toList();

        assertThat(grid).hasSize(861);
        assertThat(RetrievalWeightSearch.GRID_SIZE).isEqualTo(861);
        assertThat(grid).allSatisfy(d ->
                assertThat(d.bm25() + d.tokenSet() + d.ngram()).isCloseTo(1.0, within(1e-9)));
        // 세 꼭짓점(각 항만 쓰는 세팅)이 모두 격자에 있어야 경계가 탐색된다.
        assertThat(grid).contains(new Direction(1.0, 0.0, 0.0),
                new Direction(0.0, 1.0, 0.0), new Direction(0.0, 0.0, 1.0));
    }

    /**
     * Purpose: property — 해상도 감사는 "거친 격자 ⊂ 촘촘한 격자" 위에서만 성립한다. 이게 깨지면
     * 감사가 재는 값이 "n 분할로 훑었을 때의 최고점" 이 아니게 되는데, 숫자는 그럴듯하게 나온다.
     */
    @Test
    @DisplayName("감사 분할 수는 모두 SIMPLEX_STEPS 의 약수이고, 점의 minSteps 는 그 포함관계와 일치한다")
    void auditResolutionsPartitionTheGridByContainment() {
        assertThat(RetrievalWeightSearch.AUDIT_RESOLUTIONS).isSorted();
        assertThat(RetrievalWeightSearch.AUDIT_RESOLUTIONS).allSatisfy(steps ->
                assertThat(RetrievalWeightSearch.SIMPLEX_STEPS % steps).isZero());

        // minSteps=n 인 점의 개수는 n 분할 격자의 크기와 정확히 같아야 한다 — 누적 집합이 곧
        // 그 해상도의 격자다.
        for (int steps : RetrievalWeightSearch.AUDIT_RESOLUTIONS) {
            long covered = RetrievalWeightSearch.grid().stream()
                    .filter(p -> p.minSteps() <= steps).count();
            assertThat(covered).isEqualTo((long) (steps + 1) * (steps + 2) / 2);
        }
    }
}
