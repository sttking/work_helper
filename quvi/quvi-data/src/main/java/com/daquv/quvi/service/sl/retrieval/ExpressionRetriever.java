package com.daquv.quvi.service.sl.retrieval;

import com.daquv.quvi.service.sl.expr.ExprComments;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.service.sl.similarity.BM25Scorer;
import com.daquv.quvi.service.sl.similarity.SimilarityStrategy;

import lombok.extern.slf4j.Slf4j;

@Slf4j
public class ExpressionRetriever {

    // evalCasesText: 이 expression 을 expected 로 갖는 EvalCase 들의 input_question 을
    // 공백 join 한 문자열. BM25 corpus 에만 들어가고 pairwise similarity 는 description-only 유지.
    public record Entry(long expressionId, String description, String exprBody, String evalCasesText) {
        public Entry(long expressionId, String description, String exprBody) {
            this(expressionId, description, exprBody, "");
        }
    }

    public record SearchResult(long expressionId, double score, int rank) {}

    /**
     * {@link #explain} 이 돌려주는 후보 1건 — 점수의 구성 요소까지 노출한다.
     * 시뮬레이터({@link RetrievalSimulator})가 "왜 이 등수인지"를 설명하는 데 쓴다.
     */
    public record ScoredCandidate(long expressionId, double score, int rank,
                                   double bm25Part, double pairwisePart,
                                   List<String> matchedTokens) {
        public ScoredCandidate {
            matchedTokens = matchedTokens == null ? List.of() : List.copyOf(matchedTokens);
        }
    }

    public record WeightedStrategy(SimilarityStrategy strategy, double weight) {}

    private final List<Entry> entries;
    private final List<WeightedStrategy> strategies;
    private final double bm25Weight;
    private final double pairwiseWeight;

    private final BM25Scorer bm25;
    private final Map<String, Set<Integer>> invertedIndex;
    private final Map<Long, String> exprBodyById;
    /** expressionId → entries 안 위치. corpus 델타가 위치를 O(1) 로 찾는다. */
    private final Map<Long, Integer> positionByExpressionId;
    // matchedTokens 설명용 — corpus token 을 position 별로 보관 (BM25Scorer 내부는 비공개).
    private final List<Set<String>> corpusTokenSets;

    public ExpressionRetriever(List<Entry> entries,
                                List<WeightedStrategy> strategies,
                                double bm25Weight,
                                double pairwiseWeight) {
        this.entries = entries == null ? List.of() : List.copyOf(entries);
        this.strategies = strategies == null ? List.of() : List.copyOf(strategies);
        this.bm25Weight = bm25Weight;
        this.pairwiseWeight = pairwiseWeight;

        List<List<String>> corpus = new ArrayList<>(this.entries.size());
        this.invertedIndex = new HashMap<>();
        this.exprBodyById = new HashMap<>(this.entries.size());
        this.corpusTokenSets = new ArrayList<>(this.entries.size());
        this.positionByExpressionId = new HashMap<>(this.entries.size());
        for (int i = 0; i < this.entries.size(); i++) {
            Entry e = this.entries.get(i);
            positionByExpressionId.putIfAbsent(e.expressionId(), i);
            List<String> tokens = tokenize(combineCorpus(e.description(), e.evalCasesText()));
            corpus.add(tokens);
            Set<String> unique = new HashSet<>(tokens);
            corpusTokenSets.add(unique);
            for (String t : unique) {
                invertedIndex.computeIfAbsent(t, k -> new HashSet<>()).add(i);
            }
            exprBodyById.put(e.expressionId(), e.exprBody());
        }
        this.bm25 = new BM25Scorer(corpus);

        log.info("ExpressionRetriever initialized — entries={}, strategies={}, bm25Weight={}, pairwiseWeight={}",
                this.entries.size(),
                this.strategies.stream().map(ws -> ws.strategy().name() + "(" + ws.weight() + ")").toList(),
                bm25Weight, pairwiseWeight);
    }

    // corpus 델타 생성자 — 바뀐 부분만 새로 받고 나머지는 base 와 공유한다.
    // exprBody·position 은 corpus 변경에 영향받지 않으므로 그대로 물려준다.
    private ExpressionRetriever(ExpressionRetriever base,
                                List<Entry> entries,
                                List<Set<String>> corpusTokenSets,
                                Map<String, Set<Integer>> invertedIndex,
                                BM25Scorer bm25) {
        this.entries = entries;
        this.corpusTokenSets = corpusTokenSets;
        this.invertedIndex = invertedIndex;
        this.bm25 = bm25;
        this.exprBodyById = base.exprBodyById;
        this.positionByExpressionId = base.positionByExpressionId;
        this.strategies = base.strategies;
        this.bm25Weight = base.bm25Weight;
        this.pairwiseWeight = base.pairwiseWeight;
    }

    public List<SearchResult> searchTopN(String query, int topK) {
        return searchTopN(query, topK, null);
    }

    public List<SearchResult> searchTopN(String query, int topK, Set<Long> scope) {
        List<ScoredCandidate> ranked = explain(query, topK, scope);
        int limit = Math.min(topK, ranked.size());
        if (limit <= 0) {
            return List.of();
        }
        List<SearchResult> top = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            ScoredCandidate c = ranked.get(i);
            top.add(new SearchResult(c.expressionId(), c.score(), c.rank()));
        }
        return top;
    }

    /**
     * {@link #searchTopN} 과 <b>동일한 후보 선정·점수 계산</b>을 수행하되, top-K 로 자르지 않고
     * 점수가 매겨진 후보 전체를 순위와 함께 돌려준다. top-K 밖으로 밀린 expression 의 실제 등수와
     * 그 등수를 만든 요소(bm25 / pairwise / 매칭 토큰)를 알아야 하는 시뮬레이터 전용 진입점이다.
     *
     * <p>후보 선정이 {@code topK} 에 의존하므로(아래 확장 규칙) 인자로 계속 받는다 — 여기서 topK 를
     * 무시하고 전체를 채점하면 운영 경로와 결과가 갈린다.
     *
     * <p>반환 목록에 없는 expression 은 운영 경로에서도 채점되지 않은 것 (= 후보 밖).
     */
    public List<ScoredCandidate> explain(String query, int topK, Set<Long> scope) {
        if (entries.isEmpty() || topK <= 0) {
            return List.of();
        }
        List<String> queryTokens = tokenize(query);
        if (queryTokens.isEmpty()) {
            return List.of();
        }

        List<Integer> candidatePositions = candidatePositions(queryTokens, topK, scope);

        List<ScoredCandidate> results = new ArrayList<>(candidatePositions.size());
        for (int idx : candidatePositions) {
            Entry e = entries.get(idx);
            double retrieverScore = bm25.score(queryTokens, idx);
            double pairwise = 0.0;
            String desc = e.description() == null ? "" : e.description();
            if (!strategies.isEmpty()) {
                for (WeightedStrategy ws : strategies) {
                    pairwise += ws.weight() * ws.strategy().calculate(query, desc);
                }
            }
            double combined = bm25Weight * retrieverScore + pairwiseWeight * pairwise;
            results.add(new ScoredCandidate(e.expressionId(), combined, 0,
                    bm25Weight * retrieverScore, pairwiseWeight * pairwise,
                    matchedTokens(queryTokens, idx)));
        }

        results.sort(Comparator.comparingDouble(ScoredCandidate::score).reversed());
        List<ScoredCandidate> ranked = new ArrayList<>(results.size());
        for (int i = 0; i < results.size(); i++) {
            ScoredCandidate c = results.get(i);
            ranked.add(new ScoredCandidate(c.expressionId(), c.score(), i + 1,
                    c.bm25Part(), c.pairwisePart(), c.matchedTokens()));
        }
        return ranked;
    }

    /**
     * 채점 대상 후보의 위치. {@link #explain} 과 {@link #features} 가 <b>같은 집합·같은 순서</b>를
     * 받도록 한 곳에서만 만든다 — 순서가 갈리면 동점 처리가 갈려 top-K 경계에서 답이 달라진다.
     *
     * <p>{@code scope} 가 null 이 아니면 그 안의 expression 만 후보다. 확장 여부도 범위 안 개수로
     * 판정해야 한다 — 전체 corpus 개수로 정하면 범위 안 매칭이 K 보다 적어도 확장이 꺼져 K 개가 안 찬다.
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
        // 후보가 topK보다 적으면 전체 entry로 확장 — token 매칭 밖이라도 BM25/pairwise 점수로 잡힐 기회 보장.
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
        return scope == null || scope.contains(entries.get(position).expressionId());
    }

    /**
     * 후보별 <b>가중치를 곱하기 전</b>의 원재료. weight 탐색이 같은 유사도를 수백 번 다시 계산하지
     * 않도록 한 번만 뽑아 두는 용도다 ({@link CandidateFeatures}).
     *
     * <p>계약: {@code explain} 의 점수와 정확히 같은 식으로 복원된다 —
     * {@code score = bm25Weight·bm25[i] + pairwiseWeight·Σ(strategy[s].weight·pairwise[s][i])}.
     * 한쪽 채점 규칙만 바꾸면 튜닝 최적점이 운영과 어긋난다.
     *
     * <p>{@code scope} 는 받지 않는다 — 튜닝 경로는 항상 전체 corpus 를 채점한다.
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
            ids[i] = e.expressionId();
            bm25Scores[i] = bm25.score(queryTokens, idx);
            String desc = e.description() == null ? "" : e.description();
            for (int s = 0; s < strategies.size(); s++) {
                pairwise[s][i] = strategies.get(s).strategy().calculate(query, desc);
            }
        }
        return new CandidateFeatures(ids, bm25Scores, pairwise);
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

    /** 인덱싱된 entry 목록 (불변). 시뮬레이터가 description 을 갈아끼운 probe 를 만들 때 쓴다. */
    public List<Entry> entries() {
        return entries;
    }

    /**
     * corpus 보강분({@code evalCasesText})만 몇 개 갈아끼운 retriever.
     *
     * <p>{@link #withEntries} 로 통째로 다시 짓는 것과 <b>같은 값</b>을 내되, 바뀐 문서 수에만
     * 비례하는 비용으로 만든다 — held-out 채점은 case 마다 문서 한두 개만 달라지는데 전체를 다시
     * 색인하면 비용이 (case 수 × entry 수) 로 곱해진다.
     *
     * <p>원본은 안 건드린다. 바뀌지 않은 문서의 토큰 집합·역색인 항목은 그대로 공유하고, 바뀐
     * 문서가 얻거나 잃은 단어의 posting 만 새로 만든다. BM25 의 collection 통계 보정은
     * {@link BM25Scorer#withDocsReplaced} 가 한다.
     *
     * @param newCorpusByExpressionId expressionId → 새 {@code evalCasesText}. 여기 없는 expression 은
     *        그대로 둔다. 모르는 id 는 무시한다.
     */
    ExpressionRetriever withCorpusReplaced(Map<Long, String> newCorpusByExpressionId) {
        if (newCorpusByExpressionId == null || newCorpusByExpressionId.isEmpty()) {
            return this;
        }
        List<Entry> newEntries = new ArrayList<>(entries);
        List<Set<String>> newTokenSets = new ArrayList<>(corpusTokenSets);
        Map<String, Set<Integer>> newInverted = new HashMap<>(invertedIndex);
        Map<Integer, List<String>> replacedTokens = new HashMap<>();

        for (Map.Entry<Long, String> change : newCorpusByExpressionId.entrySet()) {
            Integer pos = positionByExpressionId.get(change.getKey());
            if (pos == null) continue;
            Entry old = entries.get(pos);
            Entry updated = new Entry(old.expressionId(), old.description(), old.exprBody(),
                    change.getValue());
            newEntries.set(pos, updated);

            List<String> tokens = tokenize(combineCorpus(updated.description(), updated.evalCasesText()));
            replacedTokens.put(pos, tokens);
            Set<String> unique = new HashSet<>(tokens);
            Set<String> before = corpusTokenSets.get(pos);
            newTokenSets.set(pos, unique);

            // posting 은 잃은 단어에서 빼고 얻은 단어에 넣는다 — 건드리는 항목만 새 Set 으로
            // 복사해야 원본 인덱스가 오염되지 않는다(다른 case 가 같은 base 를 계속 쓴다).
            for (String t : before) {
                if (unique.contains(t)) continue;
                Set<Integer> postings = new HashSet<>(newInverted.getOrDefault(t, Set.of()));
                postings.remove(pos);
                if (postings.isEmpty()) newInverted.remove(t);
                else newInverted.put(t, postings);
            }
            for (String t : unique) {
                if (before.contains(t)) continue;
                Set<Integer> postings = new HashSet<>(newInverted.getOrDefault(t, Set.of()));
                postings.add(pos);
                newInverted.put(t, postings);
            }
        }

        return new ExpressionRetriever(this, newEntries, newTokenSets, newInverted,
                bm25.withDocsReplaced(replacedTokens));
    }

    /**
     * 같은 strategy·가중치로 entry 만 교체한 retriever. 시뮬레이션이 운영과 어긋나지 않도록
     * 가중치를 재해석하지 않고 <b>현재 인스턴스의 것을 그대로</b> 물려준다.
     */
    public ExpressionRetriever withEntries(List<Entry> newEntries) {
        return new ExpressionRetriever(newEntries, strategies, bm25Weight, pairwiseWeight);
    }

    public int corpusSize() {
        return entries.size();
    }

    public String exprBodyOf(long expressionId) {
        return exprBodyById.get(expressionId);
    }

    public Set<String> searchTopNExprBodies(String query, int topK) {
        return searchTopNExprBodies(query, topK, null);
    }

    /** body scope 안에서 top-K. allowedBodies=null → 전체 corpus, empty → 빈 결과. */
    public Set<String> searchTopNExprBodies(String query, int topK, Set<String> allowedBodies) {
        Set<Long> idScope = null;
        if (allowedBodies != null) {
            idScope = idsOfBodies(allowedBodies);
            if (idScope.isEmpty()) {
                return Set.of();
            }
        }
        List<SearchResult> top = searchTopN(query, topK, idScope);
        // 순위 순서를 지킨다 — 분석 근거가 후보의 순위를 이 순서로 읽는다.
        Set<String> bodies = new LinkedHashSet<>(top.size());
        for (SearchResult r : top) {
            String body = exprBodyById.get(r.expressionId());
            if (body != null) bodies.add(body);
        }
        return bodies;
    }

    /** 본문 key({@code ExprComments.keyOf}) 가 {@code bodies} 에 있는 entry 의 id. */
    public Set<Long> idsOfBodies(Set<String> bodies) {
        Set<Long> ids = new HashSet<>(bodies.size() * 2);
        for (Entry e : entries) {
            if (bodies.contains(e.exprBody())) {
                ids.add(e.expressionId());
            }
        }
        return ids;
    }

    private static String combineCorpus(String description, String evalCasesText) {
        String d = description == null ? "" : description;
        String t = evalCasesText == null ? "" : evalCasesText;
        if (d.isEmpty()) return t;
        if (t.isEmpty()) return d;
        return d + " " + t;
    }

    public static List<String> tokenize(String text) {
        return TextRetriever.tokenize(text);
    }
}
