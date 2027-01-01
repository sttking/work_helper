package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.function.BiFunction;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.retrieval.RetrievalWeightSearch.Direction;
import com.daquv.quvi.service.sl.retrieval.RetrievalWeightSearch.GridPoint;

/**
 * Purpose: invariant — 제안은 고르지 않은 case 위에서 확인된 개선일 때만 나오고, 동점이면 현재를
 * 유지하며, 최고점이 절벽 가장자리에 있어도 평탄 구간 안쪽을 고른다. 단일 최고점을 그대로 채택하면
 * 같은 case 로 고르고 같은 case 로 재서 낙관적인 제안이 사람이 재확인하지 않는 승인 경로(머지 모달)로
 * 그대로 들어간다.
 *
 * Rule: SLR-C14
 */
class WeightSelectionTest {

    private static final int N = 60;

    private static final List<GridPoint> GRID = RetrievalWeightSearch.grid();

    /** score(방향, case 번호) 로 채운 점수표. */
    private static double[][] table(BiFunction<Direction, Integer, Double> score) {
        double[][] t = new double[GRID.size()][N];
        for (int p = 0; p < t.length; p++) {
            for (int i = 0; i < N; i++) t[p][i] = score.apply(GRID.get(p).direction(), i);
        }
        return t;
    }

    private static double[] incumbentScores(Direction d, BiFunction<Direction, Integer, Double> score) {
        double[] v = new double[N];
        for (int i = 0; i < N; i++) v[i] = score.apply(d, i);
        return v;
    }

    @Test
    @DisplayName("모든 점수가 같으면 현재를 유지한다 — 동점은 변경이 아니다")
    void allTiedKeepsIncumbent() {
        BiFunction<Direction, Integer, Double> flat = (d, i) -> 0.5;
        double[][] t = table(flat);

        WeightSelection.Result r = WeightSelection.select(GRID, t,
                incumbentScores(GRID.get(0).direction(), flat));

        assertThat(r.index()).isEqualTo(WeightSelection.KEEP);
    }

    @Test
    @DisplayName("현재가 최고점 근처 평탄 구간 안이면 더 높은 점이 있어도 현재를 유지한다")
    void incumbentInsidePlateauIsKept() {
        // 현재(bm25=0.5 근처) 점수가 최고(0.80)보다 0.1%p 낮다 — 허용 폭 0.5%p 안.
        Direction incumbent = new Direction(0.5, 0.25, 0.25);
        BiFunction<Direction, Integer, Double> score =
                (d, i) -> d.sameAs(incumbent) ? 0.799 : (d.bm25() > 0.9 ? 0.80 : 0.6);
        double[][] t = table(score);

        WeightSelection.Result r = WeightSelection.select(GRID, t, incumbentScores(incumbent, score));

        assertThat(r.index()).isEqualTo(WeightSelection.KEEP);
    }

    @Test
    @DisplayName("전 case 에서 일관된 개선이면 제안하고, 최고점이 아니라 평탄 구간 안쪽을 고른다")
    void consistentGainPicksPlateauCenterNotEdge() {
        Direction incumbent = new Direction(0.0, 0.5, 0.5);
        // bm25 비중 0.3~0.7 은 평탄(0.9), 0.725 한 점만 0.92 로 튀고 그 위는 절벽(0.5).
        BiFunction<Direction, Integer, Double> score = (d, i) -> {
            double b = d.bm25();
            if (Math.abs(b - 0.725) < 1e-9 && Math.abs(d.tokenSet() - 0.275) < 1e-9) return 0.9;
            if (b >= 0.3 - 1e-9 && b <= 0.7 + 1e-9) return 0.9;
            if (b > 0.7) return 0.5;
            return 0.6;
        };
        double[][] t = table(score);

        WeightSelection.Result r = WeightSelection.select(GRID, t, incumbentScores(incumbent, score));

        assertThat(r.index()).isNotEqualTo(WeightSelection.KEEP);
        double chosen = GRID.get(r.index()).direction().bm25();
        assertThat(chosen).as("절벽 쪽 가장자리가 아니라 구간 안쪽").isBetween(0.35, 0.65);
        assertThat(r.validatedGain()).isGreaterThan(0.2);
    }

    @Test
    @DisplayName("이득이 소수 case 의 우연이면 — 교차 검증이 소음으로 보고 현재를 유지한다")
    void gainFromAFewCasesIsNoise() {
        Direction incumbent = new Direction(0.0, 0.5, 0.5);
        Direction lucky = new Direction(1.0, 0.0, 0.0);
        // 한 case(0번)만 lucky 에서 +0.5, 나머지는 현재와 같다. 전체로는 최고점이라 고르지만,
        // 그 case 를 뺀 test 쪽에선 이득이 0 이다.
        BiFunction<Direction, Integer, Double> score =
                (d, i) -> d.sameAs(lucky) && i == 0 ? 1.0 : 0.5;
        double[][] t = table(score);

        WeightSelection.Result r = WeightSelection.select(GRID, t, incumbentScores(incumbent, score));

        assertThat(r.index()).isEqualTo(WeightSelection.KEEP);
    }

    @Test
    @DisplayName("현재 방향이 정의되지 않으면 검증 없이 평탄 구간 중심을 채택한다")
    void undefinedIncumbentAdoptsCenterWithoutValidation() {
        BiFunction<Direction, Integer, Double> score = (d, i) -> d.bm25() >= 0.5 ? 0.9 : 0.4;
        double[][] t = table(score);

        WeightSelection.Result r = WeightSelection.select(GRID, t, null);

        assertThat(r.index()).isNotEqualTo(WeightSelection.KEEP);
        assertThat(r.validatedGain()).isNull();
        assertThat(GRID.get(r.index()).direction().bm25()).isGreaterThanOrEqualTo(0.5);
    }

    @Test
    @DisplayName("같은 입력에는 같은 승자가 나온다")
    void deterministic() {
        Direction incumbent = new Direction(0.0, 0.5, 0.5);
        BiFunction<Direction, Integer, Double> score = (d, i) -> 0.5 + 0.4 * d.bm25();
        double[][] t = table(score);
        double[] inc = incumbentScores(incumbent, score);

        assertThat(WeightSelection.select(GRID, t, inc)).isEqualTo(WeightSelection.select(GRID, t, inc));
    }
}
