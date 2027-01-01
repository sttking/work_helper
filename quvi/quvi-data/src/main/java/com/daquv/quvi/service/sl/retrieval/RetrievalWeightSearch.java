package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Retrieval weight 탐색 공간의 정의.
 *
 * <p>저장되는 weight 는 4 개지만 <b>검색 순위를 정하는 자유도는 2 개</b>다. 점수가
 * {@code A·[bm25] + B·[token_set] + C·[ngram]} 이고 {@code A = bm25}, {@code B = pairwise_sum ×
 * token_set}, {@code C = pairwise_sum × ngram} 이라, 4 개 값은 이 세 계수로만 순위에 관여한다.
 * 게다가 세 계수에 같은 양수를 곱하면 모든 점수가 같은 배로 커져 <b>순위가 그대로다</b> — 크기는
 * 의미가 없고 방향만 의미가 있다.
 *
 * <p>그래서 탐색은 {@code A+B+C=1} 인 삼각형 위의 {@link Direction} 격자를 <b>전수</b>로 훑는다.
 * 이렇게 하면:
 * <ul>
 *   <li>4 개 값을 각각 훑는 것 대비 지점이 {@code (n+1)⁴} → {@code (n+1)(n+2)/2} 로 줄고,</li>
 *   <li>범위 상한을 고를 필요가 없다 — 삼각형이 모든 방향을 빠짐없이 덮는다. bm25 를 안 쓰는
 *       세팅({@code A=0})도 pairwise 를 안 쓰는 세팅({@code B=C=0})도 경계로 포함된다.</li>
 *   <li>축 방향으로만 더듬던 이전 방식과 달리 국소 최적에 갇히지 않는다.</li>
 * </ul>
 *
 * <p>⚠️ 정규화하는 것은 <b>탐색</b>이지 <b>저장</b>이 아니다. 저장까지 정규형으로 적으면 순위가
 * 하나도 안 바뀐 제안에서도 값이 달라져 "가중치 3 개 변경" 으로 보고된다 — 이득은 없고 승인 흐름의
 * 신뢰만 깎는다. 저장 표현은 {@link #toWeights} 가 현재 값을 최대한 살려서 고른다.
 */
public final class RetrievalWeightSearch {

    /** 개별 weight 값의 상한 — 저장 표현을 고를 때의 제약이다 (탐색 범위가 아니다). */
    public static final double WEIGHT_MAX = 2.0;

    /**
     * 삼각형 한 변의 분할 수. 인접 격자점 간격 = 1/40 = 0.025.
     *
     * <p>측정으로 정한 값이다(2026-08-07, 실 데이터 4 회). 80 분할은 40 분할을 <b>한 번도</b>
     * 이기지 못했고, 20 분할은 한 번 졌다(soft set recall 0.98038 → 0.98123). 그 아래는 더 자주
     * 진다. 비용은 판단 근거가 아니었다 — 잡 시간의 90% 이상이 재료 빌드({@code case × entry})라
     * 격자를 4 배로 늘려도 총 시간은 3% 만 는다.
     *
     * <p>바꾸려면 {@link #AUDIT_RESOLUTIONS} 에 후보를 넣고 한 번 돌려 로그의 recall 곡선을 본다 —
     * 값이 안 움직이는 지점이 답이다.
     */
    public static final int SIMPLEX_STEPS = 40;

    /**
     * 해상도 감사에 쓰는 분할 수 — 오름차순이고 모두 {@link #SIMPLEX_STEPS} 의 약수다.
     *
     * <p>약수 관계라 거친 격자는 촘촘한 격자의 <b>부분집합</b>이다({@code i/20 == 2i/40}). 그래서
     * 격자를 한 번 훑으면서 점마다 "몇 분할부터 존재하는가"({@link GridPoint#minSteps})를 같이
     * 들고 다니면, 해상도별 최고점을 <b>추가 평가 없이</b> 전부 얻는다 — 전부 현재 격자 안쪽이라
     * 감사 비용이 0 이다. 해상도마다 따로 돌리면 거친 격자의 점을 매번 다시 재게 된다.
     *
     * <p>남겨 두는 이유: 지금 분할 수가 아직 필요한지가 데이터마다 다르다. 위 4 회 중 2 회는 10
     * 분할에서 이미 포화였고 1 회만 40 분할이 값을 바꿨다. 카탈로그가 바뀌면 이 균형도 바뀌므로,
     * 매 튜닝이 "지금 해상도가 일을 하고 있는가" 를 함께 찍는다.
     */
    public static final List<Integer> AUDIT_RESOLUTIONS = List.of(10, 20, SIMPLEX_STEPS);

    /** 격자점 개수 — {@code i+j+k = SIMPLEX_STEPS} 인 비음 정수해의 수. 진행률 상한이 이 값이다. */
    public static final int GRID_SIZE = (SIMPLEX_STEPS + 1) * (SIMPLEX_STEPS + 2) / 2;

    /** 저장 표현의 소수 자리 — 운영자가 읽는 값이라 격자에 맞춘다. */
    public static final double GRID_PRECISION = 0.01;

    private static final double EPS = 1e-9;

    private RetrievalWeightSearch() {}

    /**
     * 순위를 정하는 계수 방향. 항상 {@code bm25 + tokenSet + ngram == 1} 로 정규화되어 있다.
     *
     * <p>같은 Direction 이면 어떤 크기로 적어도 검색 결과가 완전히 같다 — 이 동치가 탐색 공간을
     * 2 차원으로 접는 근거이자, "값은 달라졌지만 변경이 아니다" 를 판정하는 근거다.
     */
    public record Direction(double bm25, double tokenSet, double ngram) {

        /** @return 세 계수가 모두 0 이면 {@code null} — 방향이 정의되지 않는다 (모든 점수가 0). */
        static Direction normalized(double a, double b, double c) {
            double sum = a + b + c;
            if (sum <= EPS) {
                return null;
            }
            return new Direction(a / sum, b / sum, c / sum);
        }

        boolean sameAs(Direction other) {
            return other != null
                    && Math.abs(bm25 - other.bm25) < 1e-9
                    && Math.abs(tokenSet - other.tokenSet) < 1e-9
                    && Math.abs(ngram - other.ngram) < 1e-9;
        }
    }

    /**
     * 저장된 4 개 weight 가 가리키는 방향.
     *
     * @return 모든 계수가 0 이면 {@code null} (모든 후보 점수가 0 인 축퇴 상태 — 비교 기준이 못 된다).
     */
    public static Direction directionOf(Map<String, Double> weights) {
        double bm25 = value(weights, RetrievalConfigKeys.WEIGHT_BM25);
        double pairwise = value(weights, RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM);
        return Direction.normalized(bm25,
                pairwise * value(weights, RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD),
                pairwise * value(weights, RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD));
    }

    /**
     * 격자점 하나.
     *
     * @param minSteps 이 점을 포함하는 가장 거친 {@link #AUDIT_RESOLUTIONS} 분할 수. 감사에서
     *        "이 점은 n 분할로 탐색했어도 나왔다" 를 판정하는 값이다.
     */
    public record GridPoint(Direction direction, int minSteps) {}

    /** 삼각형 격자 전체. 순서는 고정 — 같은 입력에 같은 승자가 나와야 한다(동점은 먼저 온 쪽 유지). */
    public static List<GridPoint> grid() {
        List<GridPoint> out = new ArrayList<>(GRID_SIZE);
        for (int i = 0; i <= SIMPLEX_STEPS; i++) {
            for (int j = 0; i + j <= SIMPLEX_STEPS; j++) {
                int k = SIMPLEX_STEPS - i - j;
                out.add(new GridPoint(new Direction((double) i / SIMPLEX_STEPS,
                        (double) j / SIMPLEX_STEPS,
                        (double) k / SIMPLEX_STEPS), minSteps(i, j)));
            }
        }
        return out;
    }

    /**
     * {@code steps} 분할 격자에 있으려면 좌표가 {@code SIMPLEX_STEPS/steps} 의 배수여야 한다
     * ({@code i/SIMPLEX_STEPS == (i/m)/steps}). k 는 셋의 합이 고정이라 i·j 가 배수면 따라온다.
     */
    private static int minSteps(int i, int j) {
        for (int steps : AUDIT_RESOLUTIONS) {
            int m = SIMPLEX_STEPS / steps;
            if (i % m == 0 && j % m == 0) return steps;
        }
        return SIMPLEX_STEPS;
    }

    /**
     * 방향을 저장용 4 개 weight 로 되돌린다.
     *
     * <p>되돌리는 방법은 무한히 많고(양수배 자유) <b>어느 쪽을 골라도 검색 결과는 같다</b>. 그래서
     * 현재 값을 그대로 쓸 수 있으면 그렇게 쓴다 — 그러면 방향이 안 바뀐 제안이 "변경 없음" 으로
     * 정확히 보고되고, 바뀐 제안도 두 유사도 비중({@code token_set}/{@code ngram})만 움직여서
     * 운영자가 읽기 쉽다.
     *
     * <p>현재 표현으로 담을 수 없을 때만(bm25 를 켜고 끄는 전환, 또는 값이 상한을 넘는 경우)
     * 정규형으로 떨어진다.
     */
    public static Map<String, Double> toWeights(Direction d, Map<String, Double> current) {
        double curBm25 = value(current, RetrievalConfigKeys.WEIGHT_BM25);
        double curPairwise = value(current, RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM);
        if (d.bm25() > EPS && curBm25 > EPS && curPairwise > EPS) {
            // bm25 를 현재 값에 고정하면 배율이 하나로 정해진다.
            double lambda = curBm25 / d.bm25();
            double tokenSet = lambda * d.tokenSet() / curPairwise;
            double ngram = lambda * d.ngram() / curPairwise;
            if (tokenSet <= WEIGHT_MAX + EPS && ngram <= WEIGHT_MAX + EPS) {
                return weightMap(curBm25, curPairwise, round(tokenSet), round(ngram));
            }
        }
        return canonical(d);
    }

    /**
     * 현재 표현을 못 쓸 때의 표현. 네 값이 모두 {@link #WEIGHT_MAX} 안에 들어오는 가장 큰 배율을
     * 골라 적는다 — 작은 배율은 값이 0 으로 반올림돼 방향이 뭉개진다.
     */
    private static Map<String, Double> canonical(Direction d) {
        double lambda = Double.MAX_VALUE;
        if (d.bm25() > EPS) lambda = Math.min(lambda, WEIGHT_MAX / d.bm25());
        // pairwise 쪽은 두 값의 곱이라 상한이 WEIGHT_MAX² 이다.
        if (d.tokenSet() > EPS) lambda = Math.min(lambda, WEIGHT_MAX * WEIGHT_MAX / d.tokenSet());
        if (d.ngram() > EPS) lambda = Math.min(lambda, WEIGHT_MAX * WEIGHT_MAX / d.ngram());

        double productToken = lambda * d.tokenSet();
        double productNgram = lambda * d.ngram();
        double maxProduct = Math.max(productToken, productNgram);
        double pairwise = maxProduct <= WEIGHT_MAX ? 1.0 : maxProduct / WEIGHT_MAX;
        return weightMap(round(lambda * d.bm25()), round(pairwise),
                round(productToken / pairwise), round(productNgram / pairwise));
    }

    public static double round(double v) {
        return Math.round(v / GRID_PRECISION) * GRID_PRECISION;
    }

    private static Map<String, Double> weightMap(double bm25, double pairwise,
                                                 double tokenSet, double ngram) {
        Map<String, Double> w = new LinkedHashMap<>();
        w.put(RetrievalConfigKeys.WEIGHT_BM25, bm25);
        w.put(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM, pairwise);
        w.put(RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD, tokenSet);
        w.put(RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD, ngram);
        return w;
    }

    private static double value(Map<String, Double> weights, String key) {
        Double v = weights == null ? null : weights.get(key);
        return v == null ? 0.0 : v;
    }
}
