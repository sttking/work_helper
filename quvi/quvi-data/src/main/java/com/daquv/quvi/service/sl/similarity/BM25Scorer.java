package com.daquv.quvi.service.sl.similarity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Retriever-level BM25 scorer.
 *
 * <p>{@link SimilarityStrategy} 와 달리 pairwise 가 아니다 — collection-wide 통계
 * (term document frequency, average document length) 가 필요해 retriever 자체의
 * scoring 메커니즘으로 들어간다 — retriever-level scoring slot.
 *
 * <p>외부 라이브러리 의존 없음 (Java stdlib 만 사용). Okapi BM25 표준 식.
 *
 * <p>corpus 통계는 생성자에서 전부 사전 계산한다 — 그래서 {@link #score(List, int)} 는
 * query token 수에만 비례하고, 대신 <b>corpus 가 바뀌면 이 객체를 다시 만들어야 한다</b>.
 * 문서 몇 개만 바뀌는 경우는 {@link #withDocsReplaced} 로 전체 재구축을 피한다.
 *
 * <p>K1, b 기본값은 BM25 문헌의 일반 권장 (k1=1.2, b=0.75). domain description 분포에
 * 따라 eval 위에서 조정 가능.
 */
public class BM25Scorer {

    public static final double DEFAULT_K1 = 1.2;
    public static final double DEFAULT_B = 0.75;

    private final double k1;
    private final double b;
    private final int N;
    private final double avgdl;
    private final Map<String, Integer> df;
    private final List<Map<String, Integer>> tf;
    private final int[] docLengths;

    public BM25Scorer(List<List<String>> corpus) {
        this(corpus, DEFAULT_K1, DEFAULT_B);
    }

    public BM25Scorer(List<List<String>> corpus, double k1, double b) {
        if (corpus == null) {
            throw new IllegalArgumentException("corpus is null");
        }
        this.k1 = k1;
        this.b = b;
        this.N = corpus.size();
        this.tf = new ArrayList<>(N);
        this.docLengths = new int[N];
        Map<String, Integer> dfMap = new HashMap<>();
        long totalLen = 0;
        for (int i = 0; i < N; i++) {
            List<String> doc = corpus.get(i);
            Map<String, Integer> docTf = new HashMap<>();
            if (doc != null) {
                for (String token : doc) {
                    docTf.merge(token, 1, Integer::sum);
                }
                docLengths[i] = doc.size();
                totalLen += doc.size();
            }
            tf.add(docTf);
            for (String term : docTf.keySet()) {
                dfMap.merge(term, 1, Integer::sum);
            }
        }
        this.df = dfMap;
        this.avgdl = N == 0 ? 0.0 : (double) totalLen / N;
    }

    private BM25Scorer(double k1, double b, int N, double avgdl,
                       Map<String, Integer> df, List<Map<String, Integer>> tf, int[] docLengths) {
        this.k1 = k1;
        this.b = b;
        this.N = N;
        this.avgdl = avgdl;
        this.df = df;
        this.tf = tf;
        this.docLengths = docLengths;
    }

    /**
     * 문서 몇 개의 토큰만 갈아끼운 scorer. 원본은 그대로 두고 새 인스턴스를 돌려준다.
     *
     * <p>전체 재구축과 <b>정확히 같은 값</b>을 낸다 — 근사가 아니다. 문서 하나를 바꾸면 그 문서의
     * {@code tf}·길이뿐 아니라 <b>collection 통계도 함께</b> 움직이기 때문에 셋을 모두 보정한다:
     * 문서에서 어떤 단어가 완전히 사라지면 {@code df} 가 1 줄어 그 단어의 idf 가 <b>모든 문서에서</b>
     * 바뀌고, 문서 길이가 변하면 {@code avgdl} 이 바뀌어 <b>모든 문서의</b> 길이 정규화가 바뀐다.
     * 셋 중 하나라도 빠뜨리면 결과는 예외 없이 "조금 다른 점수" 로 나온다.
     *
     * @param replaced 문서 index → 새 토큰 목록. 범위 밖 index 는 무시한다.
     */
    public BM25Scorer withDocsReplaced(Map<Integer, List<String>> replaced) {
        if (replaced == null || replaced.isEmpty()) {
            return this;
        }
        List<Map<String, Integer>> newTf = new ArrayList<>(tf);
        int[] newLengths = docLengths.clone();
        Map<String, Integer> newDf = new HashMap<>(df);
        long totalLen = 0;
        for (int len : docLengths) {
            totalLen += len;
        }

        for (Map.Entry<Integer, List<String>> e : replaced.entrySet()) {
            int docId = e.getKey();
            if (docId < 0 || docId >= N) continue;

            // 옛 문서가 df 에 기여한 몫을 걷어낸다 — 기여는 문서당 단어 1회(집합 기준)다.
            for (String term : newTf.get(docId).keySet()) {
                Integer cur = newDf.get(term);
                if (cur == null) continue;
                if (cur <= 1) newDf.remove(term);
                else newDf.put(term, cur - 1);
            }

            List<String> doc = e.getValue();
            Map<String, Integer> docTf = new HashMap<>();
            if (doc != null) {
                for (String token : doc) {
                    docTf.merge(token, 1, Integer::sum);
                }
            }
            for (String term : docTf.keySet()) {
                newDf.merge(term, 1, Integer::sum);
            }

            totalLen += (doc == null ? 0 : doc.size()) - newLengths[docId];
            newLengths[docId] = doc == null ? 0 : doc.size();
            newTf.set(docId, docTf);
        }

        double newAvgdl = N == 0 ? 0.0 : (double) totalLen / N;
        return new BM25Scorer(k1, b, N, newAvgdl, newDf, newTf, newLengths);
    }

    public double score(List<String> queryTokens, int docId) {
        if (N == 0 || docId < 0 || docId >= N || queryTokens == null) {
            return 0.0;
        }
        Map<String, Integer> docTf = tf.get(docId);
        int dl = docLengths[docId];
        double score = 0.0;
        for (String q : queryTokens) {
            int n = df.getOrDefault(q, 0);
            if (n == 0) continue;
            int f = docTf.getOrDefault(q, 0);
            if (f == 0) continue;
            double idf = Math.log((N - n + 0.5) / (n + 0.5) + 1.0);
            double normalizer = avgdl == 0 ? 1.0 : (1.0 - b + b * dl / avgdl);
            double tfPart = (f * (k1 + 1.0)) / (f + k1 * normalizer);
            score += idf * tfPart;
        }
        return score;
    }

    public int corpusSize() {
        return N;
    }
}
