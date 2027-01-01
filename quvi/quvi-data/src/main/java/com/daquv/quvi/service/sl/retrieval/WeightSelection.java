package com.daquv.quvi.service.sl.retrieval;

import java.util.List;

import com.daquv.quvi.service.sl.retrieval.RetrievalWeightSearch.Direction;
import com.daquv.quvi.service.sl.retrieval.RetrievalWeightSearch.GridPoint;

/**
 * 격자 점수표에서 제안할 방향을 고르는 규칙. 채점은 하지 않고 case 별 점수만 받는 순수 계산이다.
 *
 * <p>격자 861 점 중 단일 최고점을 고르면 그 점수는 고른 순간 낙관적이다 — 같은 case 로 고르고 같은
 * case 로 쟀기 때문이다. 이 규칙은 (1) 최고점 근처 <b>평탄 구간의 중심</b>을 고르고 (2) 같은 절차를
 * case 를 나눠 다시 돌려 <b>고르지 않은 case 위에서의 이득</b>을 재며 (3) 그 이득이 소음 안이면
 * 현재를 유지한다.
 *
 * <p>현재 방향이 평탄 구간 안이면 항상 현재를 유지한다 — 동점이면 바꾸지 않는다.
 */
final class WeightSelection {

    /** 교차 검증 분할 수. case 가 이보다 적으면 case 수만큼(leave-one-out)으로 줄어든다. */
    static final int FOLDS = 5;

    /** 평탄 구간 폭 — 최고점에서 case 수의 0.5% 이내(합 단위). */
    static final double PLATEAU_TOLERANCE = 0.005;

    /** 검증 이득이 이 배수 × 표준오차를 넘어야 제안한다. */
    static final double NOISE_Z = 1.0;

    /** 현재 방향 유지를 뜻하는 인덱스. */
    static final int KEEP = -1;

    /**
     * @param index {@code grid} 의 인덱스. {@link #KEEP} 이면 제안 없음.
     * @param validatedGain 고르지 않은 case 위에서의 평균 이득(soft set recall). 현재 방향이 없거나
     *        case 가 모자라 검증하지 못했으면 {@code null}.
     */
    record Result(int index, Double validatedGain) {}

    private WeightSelection() {}

    /**
     * @param gridScores {@code [격자점][case]} soft set recall. case 순서는 모든 행이 같다.
     * @param incumbentScores 현재 방향의 case 별 점수. 현재 방향이 정의되지 않으면 {@code null}
     *        (이 경우 비교 기준이 없어 검증 없이 평탄 구간 중심을 채택한다).
     */
    static Result select(List<GridPoint> grid, double[][] gridScores, double[] incumbentScores) {
        int n = gridScores.length == 0 ? 0 : gridScores[0].length;
        if (n == 0) return new Result(KEEP, null);

        int[] all = new int[n];
        for (int i = 0; i < n; i++) all[i] = i;
        int chosen = pick(grid, gridScores, incumbentScores, all);
        if (incumbentScores == null) return new Result(chosen, null);
        if (chosen == KEEP) return new Result(KEEP, null);
        if (n < 2) return new Result(KEEP, null);

        int folds = Math.min(FOLDS, n);
        double[] diff = new double[n];
        for (int k = 0; k < folds; k++) {
            int[] train = fold(n, folds, k, false);
            int picked = pick(grid, gridScores, incumbentScores, train);
            if (picked == KEEP) continue; // 이 fold 에선 현재 유지 — 이득 0
            for (int i : fold(n, folds, k, true)) {
                diff[i] = gridScores[picked][i] - incumbentScores[i];
            }
        }
        double mean = 0.0;
        for (double d : diff) mean += d;
        mean /= n;
        double var = 0.0;
        for (double d : diff) var += (d - mean) * (d - mean);
        double se = Math.sqrt(var / (n - 1) / n);
        return mean > 0 && mean > NOISE_Z * se ? new Result(chosen, mean) : new Result(KEEP, mean);
    }

    /** {@code cases} 위에서 평탄 구간 중심을 고른다. 현재 방향이 구간 안이면 {@link #KEEP}. */
    private static int pick(List<GridPoint> grid, double[][] gridScores, double[] incumbentScores,
                            int[] cases) {
        double[] totals = new double[grid.size()];
        double best = -1.0;
        for (int p = 0; p < totals.length; p++) {
            double sum = 0.0;
            for (int i : cases) sum += gridScores[p][i];
            totals[p] = sum;
            if (sum > best) best = sum;
        }
        double floor = best - PLATEAU_TOLERANCE * cases.length;
        if (incumbentScores != null) {
            double sum = 0.0;
            for (int i : cases) sum += incumbentScores[i];
            if (sum >= floor) return KEEP;
        }

        double cb = 0, ct = 0, cn = 0;
        int members = 0;
        for (int p = 0; p < totals.length; p++) {
            if (totals[p] < floor) continue;
            Direction d = grid.get(p).direction();
            cb += d.bm25();
            ct += d.tokenSet();
            cn += d.ngram();
            members++;
        }
        cb /= members;
        ct /= members;
        cn /= members;
        // 중심 자체가 구간 밖일 수 있어(구간이 오목하거나 둘로 갈릴 때) 구간 안에서 가장 가까운 점을
        // 고른다. 거리가 같으면 격자 순서가 앞선 쪽 — 같은 입력에 같은 승자.
        int nearest = KEEP;
        double nearestDist = Double.MAX_VALUE;
        for (int p = 0; p < totals.length; p++) {
            if (totals[p] < floor) continue;
            Direction d = grid.get(p).direction();
            double dist = sq(d.bm25() - cb) + sq(d.tokenSet() - ct) + sq(d.ngram() - cn);
            if (dist < nearestDist - 1e-12) {
                nearestDist = dist;
                nearest = p;
            }
        }
        return nearest;
    }

    private static double sq(double v) {
        return v * v;
    }

    /** {@code i % folds == k} 인 case (test) 이거나 그 나머지(train). */
    private static int[] fold(int n, int folds, int k, boolean test) {
        int count = 0;
        for (int i = 0; i < n; i++) {
            if ((i % folds == k) == test) count++;
        }
        int[] out = new int[count];
        int at = 0;
        for (int i = 0; i < n; i++) {
            if ((i % folds == k) == test) out[at++] = i;
        }
        return out;
    }
}
