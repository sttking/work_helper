package com.daquv.quvi.service.sl.retrieval;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import com.daquv.quvi.service.sl.similarity.SimilarityStrategy;

// Retrieval 결과는 확정이 아닌 Schema Linking LLM 입력 후보 — judgment는 caller가 수행.
/** Semantic Semantic Table 을 description 으로 찾는다. 찾는 일은 {@link TextRetriever} 가 하고 여기는 Semantic Table 의 어휘로 옮겨 담는다. */
public class TableRetriever {

    public record Entry(long tableId, String name, String description) {}

    public record SearchResult(long tableId, String name, double score, int rank) {}

    /**
     * {@link #explain} 이 돌려주는 후보 1건 — 점수의 구성 요소까지 노출한다.
     * {@link ExpressionRetriever.ScoredCandidate} 와 대칭 (semantic table 은 exprBody 대신 name 을 label 로).
     */
    public record ScoredCandidate(long tableId, String name, double score, int rank,
                                   double bm25Part, double pairwisePart,
                                   List<String> matchedTokens) {
        public ScoredCandidate {
            matchedTokens = matchedTokens == null ? List.of() : List.copyOf(matchedTokens);
        }
    }

    public record WeightedStrategy(SimilarityStrategy strategy, double weight) {}

    private final List<Entry> entries;
    private final TextRetriever core;

    public TableRetriever(List<Entry> entries,
                           List<WeightedStrategy> strategies,
                           double bm25Weight,
                           double pairwiseWeight) {
        this.entries = entries == null ? List.of() : List.copyOf(entries);
        // Semantic Table 은 description 만 점수화한다 — name 은 label 일 뿐이다.
        this.core = new TextRetriever(
                this.entries.stream().map(e -> new TextRetriever.Entry(e.tableId(), e.name(), e.description())).toList(),
                strategies == null ? List.of()
                        : strategies.stream().map(ws -> new TextRetriever.WeightedStrategy(ws.strategy(), ws.weight())).toList(),
                bm25Weight, pairwiseWeight);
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
            top.add(new SearchResult(c.tableId(), c.name(), c.score(), c.rank()));
        }
        return top;
    }

    /** top-K 로 자르지 않은 전체를 점수 구성요소와 함께 — {@link #searchTopN} 은 이것의 앞 K 개다. */
    public List<ScoredCandidate> explain(String query, int topK, Set<Long> scope) {
        return core.explain(query, topK, scope).stream()
                .map(c -> new ScoredCandidate(c.id(), c.label(), c.score(), c.rank(),
                        c.bm25Part(), c.pairwisePart(), c.matchedTokens()))
                .toList();
    }

    /** 계약은 {@link TextRetriever#features} 와 같다. */
    CandidateFeatures features(String query, int topK) {
        return core.features(query, topK);
    }

    public Set<String> searchTopNNames(String query, int topK) {
        List<SearchResult> top = searchTopN(query, topK);
        Set<String> names = new LinkedHashSet<>(top.size());
        for (SearchResult r : top) {
            if (r.name() != null) names.add(r.name());
        }
        return names;
    }

    public int corpusSize() {
        return core.corpusSize();
    }

    /** 인덱싱된 entry 목록 (불변). {@link ExpressionRetriever#entries()} 와 대칭. */
    public List<Entry> entries() {
        return entries;
    }

    public String nameOf(long tableId) {
        return core.labelOf(tableId);
    }

    static List<String> tokenize(String text) {
        return TextRetriever.tokenize(text);
    }
}
