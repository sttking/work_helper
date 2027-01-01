package com.daquv.quvi.service.sl.retrieval;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 한 질문에 대한 후보들의 <b>가중치와 무관한</b> 원재료 — retriever 가 채점 직전까지 계산해 둔 값.
 *
 * <p>점수는 {@code bm25W·[bm25] + pairwiseW·Σ(sw[s]·[pairwise[s]])} 이고 대괄호 안의 세 값은
 * 질문·후보 description 만으로 정해진다. weight 탐색은 대괄호 밖만 바꾸므로, 이걸 미리 한 번
 * 계산해 두면 평가 1회가 문자열 집합 연산 없이 내적으로 끝난다 — 안 그러면 n-gram/토큰 집합을
 * (평가 횟수 × case 수 × 후보 수) 만큼 다시 만든다.
 *
 * <p>⚠️ 후보 선정·순서는 retriever 의 운영 경로와 <b>같아야 한다</b>. 그래서 이 배열은
 * {@code ExpressionRetriever#features} / {@code TableRetriever#features} 만 만든다 — 순서가
 * 갈리면 동점 처리가 갈리고, 그건 top-K 경계에서 다른 답이 된다.
 *
 * @param ids      후보 id (expressionId 또는 tableId)
 * @param bm25     후보별 BM25 점수
 * @param pairwise {@code [strategy][candidate]} — strategy 순서는 retriever 의 strategy 목록 순서
 */
record CandidateFeatures(long[] ids, double[] bm25, double[][] pairwise) {

    /**
     * 이 가중치에서의 top-K id 집합.
     *
     * <p>동점은 후보 배열의 <b>앞선 순서</b>가 이긴다 — retriever 의 {@code explain} 이 안정 정렬
     * 후 앞에서 K 개를 자르는 것과 같은 규칙이다. 교체 조건을 {@code >} 로 두는 것이 그 규칙이므로
     * {@code >=} 로 바꾸지 말 것.
     *
     * @param strategyWeights retriever 의 strategy 순서와 같은 길이·순서
     */
    Set<Long> topK(double bm25Weight, double pairwiseWeight, double[] strategyWeights, int k) {
        int n = ids.length;
        if (n == 0 || k <= 0) {
            return Set.of();
        }
        int limit = Math.min(k, n);
        // K 는 보통 10 안팎이라 삽입 정렬된 작은 배열이 heap 보다 싸고, 동점 규칙도 그대로 나온다.
        long[] topIds = new long[limit];
        double[] topScores = new double[limit];
        int size = 0;
        for (int i = 0; i < n; i++) {
            // 운영 채점과 덧셈·곱셈 순서까지 같아야 한다 — Σ 를 먼저 끝내고 pairwiseW 를 한 번 곱한다.
            // pairwiseW 를 항마다 곱해 더하면 수학적으론 같아도 마지막 bit 가 달라져 top-K 경계의
            // 근소한 차이·동점이 뒤집힌다.
            double pairwiseSum = 0.0;
            for (int s = 0; s < pairwise.length; s++) {
                pairwiseSum += strategyWeights[s] * pairwise[s][i];
            }
            double score = bm25Weight * bm25[i] + pairwiseWeight * pairwiseSum;
            if (size == limit && score <= topScores[size - 1]) {
                continue;
            }
            int pos = size < limit ? size : limit - 1;
            while (pos > 0 && topScores[pos - 1] < score) {
                topScores[pos] = topScores[pos - 1];
                topIds[pos] = topIds[pos - 1];
                pos--;
            }
            topScores[pos] = score;
            topIds[pos] = ids[i];
            if (size < limit) size++;
        }
        Set<Long> out = new LinkedHashSet<>(size * 2);
        for (int i = 0; i < size; i++) {
            out.add(topIds[i]);
        }
        return out;
    }
}
