package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.sl.similarity.BM25Scorer;
import com.daquv.quvi.service.sl.similarity.SimilarityStrategy;

import lombok.extern.slf4j.Slf4j;

/**
 * 이름표 달린 짧은 글 묶음에서 질의와 가까운 것을 찾는다 — BM25 와 pairwise 유사도(token-set·n-gram Jaccard)의 가중합.
 *
 * <p>무엇을 찾는지 모른다. Semantic Table({@link TableRetriever})과 Document 가 각자 {@link Entry} 로 옮겨 담아 쓴다.
 * 말뭉치 통계를 생성자에서 전부 계산하므로 글이 바뀌면 새로 만든다.
 *
 * <p>결과는 확정이 아니라 LLM 이 고를 후보다 — 판단은 호출한 쪽이 한다.
 */
@Slf4j
public class TextRetriever {

    // 설정이 없을 때의 가중치. Semantic Table 의 기본값이었고 Document 검색도 같은 조합을 쓴다.
    public static final double DEFAULT_BM25_WEIGHT = 1.0;
    public static final double DEFAULT_PAIRWISE_WEIGHT = 0.5;
    public static final double DEFAULT_TOKEN_SET_WEIGHT = 0.5;
    public static final double DEFAULT_NGRAM_WEIGHT = 0.5;

    public static Map<String, Double> defaultWeights() {
        return weights(Map.of());
    }

    /**
     * 설정에 없는 가중치를 기본값으로 채운 네 가중치. 운영 검색과 자동 튜닝의 기준점이 이것 하나로 같아진다.
     *
     * @param config null 이면 빈 설정이다. 네 가중치 밖의 key 는 버린다
     */
    public static Map<String, Double> weights(Map<String, Double> config) {
        Map<String, Double> c = config == null ? Map.of() : config;
        Map<String, Double> weights = new LinkedHashMap<>();
        weights.put(RetrievalConfigKeys.WEIGHT_BM25,
                c.getOrDefault(RetrievalConfigKeys.WEIGHT_BM25, DEFAULT_BM25_WEIGHT));
        weights.put(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM,
                c.getOrDefault(RetrievalConfigKeys.WEIGHT_PAIRWISE_SUM, DEFAULT_PAIRWISE_WEIGHT));
        weights.put(RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD,
                c.getOrDefault(RetrievalConfigKeys.WEIGHT_TOKEN_SET_JACCARD, DEFAULT_TOKEN_SET_WEIGHT));
        weights.put(RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD,
                c.getOrDefault(RetrievalConfigKeys.WEIGHT_NGRAM_JACCARD, DEFAULT_NGRAM_WEIGHT));
        return weights;
    }

    /** @param text 점수를 매기는 글. null 이면 빈 글이다 */
    public record Entry(long id, String label, String text) {}

    public record WeightedStrategy(SimilarityStrategy strategy, double weight) {}

    /** 후보 1건 — 점수의 구성 요소까지 담아 "왜 이 등수인지"를 설명할 수 있다. */
    public record ScoredCandidate(long id, String label, double score, int rank,
                                  double bm25Part, double pairwisePart, List<String> matchedTokens) {
        public ScoredCandidate {
            matchedTokens = matchedTokens == null ? List.of() : List.copyOf(matchedTokens);
        }
    }

    private final List<Entry> entries;
    private final List<WeightedStrategy> strategies;
    private final double bm25Weight;
    private final double pairwiseWeight;

    private final BM25Scorer bm25;
    private final Map<String, Set<Integer>> invertedIndex;
    private final Map<Long, String> labelById;
    // matchedTokens 설명용 — corpus token 을 position 별로 보관 (BM25Scorer 내부는 비공개).
    private final List<Set<String>> corpusTokenSets;

    public TextRetriever(List<Entry> entries, List<WeightedStrategy> strategies,
                         double bm25Weight, double pairwiseWeight) {
        this.entries = entries == null ? List.of() : List.copyOf(entries);
        this.strategies = strategies == null ? List.of() : List.copyOf(strategies);
        this.bm25Weight = bm25Weight;
        this.pairwiseWeight = pairwiseWeight;

        List<List<String>> corpus = new ArrayList<>(this.entries.size());
        this.invertedIndex = new HashMap<>();
        this.labelById = new HashMap<>(this.entries.size());
        this.corpusTokenSets = new ArrayList<>(this.entries.size());
        for (int i = 0; i < this.entries.size(); i++) {
            Entry e = this.entries.get(i);
            List<String> tokens = tokenize(e.text());
            corpus.add(tokens);
            Set<String> unique = new HashSet<>(tokens);
            corpusTokenSets.add(unique);
            for (String t : unique) {
                invertedIndex.computeIfAbsent(t, k -> new HashSet<>()).add(i);
            }
            labelById.put(e.id(), e.label());
        }
        this.bm25 = new BM25Scorer(corpus);

        log.debug("TextRetriever initialized — entries={}, strategies={}, bm25Weight={}, pairwiseWeight={}",
                this.entries.size(),
                this.strategies.stream().map(ws -> ws.strategy().name() + "(" + ws.weight() + ")").toList(),
                bm25Weight, pairwiseWeight);
    }

    /**
     * 점수가 매겨진 후보 전체를 순위·구성요소와 함께 돌려준다. 후보 선정이 {@code topK} 에 의존하므로(확장 규칙) 자르지 않아도
     * 인자로 계속 받는다 — 무시하고 전체를 채점하면 운영 경로와 결과가 갈린다.
     *
     * @param scope null 이면 전체, 아니면 이 id 들만
     */
    public List<ScoredCandidate> explain(String query, int topK, Set<Long> scope) {
        if (entries.isEmpty() || topK <= 0) {
            return List.of();
        }
        List<String> queryTokens = tokenize(query);
        if (queryTokens.isEmpty()) {
            return List.of();
        }

        List<ScoredCandidate> results = new ArrayList<>();
        for (int idx : candidatePositions(queryTokens, topK, scope)) {
            Entry e = entries.get(idx);
            double retrieverScore = bm25.score(queryTokens, idx);
            double pairwise = 0.0;
            String text = e.text() == null ? "" : e.text();
            for (WeightedStrategy ws : strategies) {
                pairwise += ws.weight() * ws.strategy().calculate(query, text);
            }
            double combined = bm25Weight * retrieverScore + pairwiseWeight * pairwise;
            results.add(new ScoredCandidate(e.id(), e.label(), combined, 0,
                    bm25Weight * retrieverScore, pairwiseWeight * pairwise,
                    matchedTokens(queryTokens, idx)));
        }

        results.sort(Comparator.comparingDouble(ScoredCandidate::score).reversed());
        List<ScoredCandidate> ranked = new ArrayList<>(results.size());
        for (int i = 0; i < results.size(); i++) {
            ScoredCandidate c = results.get(i);
            ranked.add(new ScoredCandidate(c.id(), c.label(), c.score(), i + 1,
                    c.bm25Part(), c.pairwisePart(), c.matchedTokens()));
        }
        return ranked;
    }

    /**
     * 후보별 <b>가중치를 곱하기 전</b>의 원재료. 계약: {@link #explain} 의 점수와 정확히 같은 식으로 복원된다 —
     * {@code score = bm25Weight·bm25[i] + pairwiseWeight·Σ(strategy[s].weight·pairwise[s][i])}.
     */
    CandidateFeatures features(String query, int topK) {
        if (entries.isEmpty() || topK <= 0) {
            return new CandidateFeatures(new long[0], new double[0], new double[strategies.size()][0]);
        }
        List<String> queryTokens = tokenize(query);
        if (queryTokens.isEmpty()) {
            return new CandidateFeatures(new long[0], new double[0], new double[strategies.size()][0]);
        }
        List<Integer> positions = candidatePositions(queryTokens, topK, null);
        int n = positions.size();
        long[] ids = new long[n];
        double[] bm25Scores = new double[n];
        double[][] pairwise = new double[strategies.size()][n];
        for (int i = 0; i < n; i++) {
            int idx = positions.get(i);
            Entry e = entries.get(idx);
            ids[i] = e.id();
            bm25Scores[i] = bm25.score(queryTokens, idx);
            String text = e.text() == null ? "" : e.text();
            for (int s = 0; s < strategies.size(); s++) {
                pairwise[s][i] = strategies.get(s).strategy().calculate(query, text);
            }
        }
        return new CandidateFeatures(ids, bm25Scores, pairwise);
    }

    /**
     * 채점 대상 후보의 위치. {@link #explain} 과 {@link #features} 가 <b>같은 집합·같은 순서</b>를 받도록 한 곳에서만 만든다 —
     * 순서가 갈리면 동점 처리가 갈려 top-K 경계에서 답이 달라진다.
     *
     * @param scope null 이면 전체, 아니면 이 id 들만 후보다
     */
    private List<Integer> candidatePositions(List<String> queryTokens, int topK, Set<Long> scope) {
        Set<Integer> positions = new HashSet<>();
        for (String t : queryTokens) {
            Set<Integer> postings = invertedIndex.get(t);
            if (postings == null) {
                continue;
            }
            for (int p : postings) {
                if (inScope(p, scope)) {
                    positions.add(p);
                }
            }
        }
        // 확장 규칙: 후보가 topK 보다 적으면 전체 entry 로 넓힌다 — token 매칭 밖이라도
        // BM25/pairwise 점수로 잡힐 기회를 준다. 범위가 있으면 확장 여부도 범위 안 개수로 판정한다 — 전체 corpus 개수로
        // 정하면 범위 안 매칭이 topK 보다 적어도 확장이 꺼져 topK 개가 안 찬다(ExpressionRetriever 와 같은 규칙).
        if (positions.size() < topK) {
            for (int i = 0; i < entries.size(); i++) {
                if (inScope(i, scope)) {
                    positions.add(i);
                }
            }
        }
        return new ArrayList<>(positions);
    }

    private boolean inScope(int position, Set<Long> scope) {
        return scope == null || scope.contains(entries.get(position).id());
    }

    private List<String> matchedTokens(List<String> queryTokens, int position) {
        Set<String> corpusTokens = corpusTokenSets.get(position);
        List<String> matched = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (String t : queryTokens) {
            if (corpusTokens.contains(t) && seen.add(t)) {
                matched.add(t);
            }
        }
        return matched;
    }

    public int corpusSize() {
        return entries.size();
    }

    public String labelOf(long id) {
        return labelById.get(id);
    }

    /** Semantic Table·Expression·Document 색인이 같은 규칙으로 쪼갠다 — 규칙을 바꾸면 세 색인이 함께 바뀐다. */
    static List<String> tokenize(String text) {
        if (text == null || text.isBlank()) {
            return List.of();
        }
        String[] parts = text.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+");
        List<String> result = new ArrayList<>(parts.length);
        for (String p : parts) {
            if (!p.isEmpty()) result.add(p);
        }
        return result;
    }
}
