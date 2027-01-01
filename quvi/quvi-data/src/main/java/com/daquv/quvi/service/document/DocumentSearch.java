package com.daquv.quvi.service.document;

import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;

import com.daquv.quvi.service.sl.retrieval.RetrievalSimulator;
import com.daquv.quvi.service.sl.retrieval.TextRetriever;

/**
 * Document 의 name·description 에서 질의를 찾아 순위를 매긴다.
 *
 * <p>Semantic Layer 가 Semantic Table 을 찾는 검색(BM25 와 token-set·n-gram Jaccard 의 가중합, {@link TextRetriever})을 그대로 쓴다 —
 * 이름과 설명을 한 글로 이어 점수를 매기고, 가중치는 그 검색의 기본값이다. n-gram Jaccard 가 한국어 조사 교착을 양쪽 방향으로 건너므로
 * 어휘 포함 검사를 따로 두지 않는다.
 *
 * <p>호출마다 말뭉치를 새로 세운다. 항목이 이름·설명뿐이라 작고, 이 검색은 파생 상태를 두지 않는다는 것이 전제다.
 */
final class DocumentSearch {

    static final int DEFAULT_K = 10;
    static final int MAX_K = 50;

    private DocumentSearch() {
    }

    /** @param searchText 점수를 매길 설명 — 인용 괄호를 걷은 것. null 이면 이름만 본다 */
    record Entry(String name, String description, String searchText) {

        Entry(String name, String description) {
            this(name, description, description);
        }
    }

    /** @param score 클수록 가깝다. 0 초과이고 상한은 없다 */
    record Hit(String name, String description, double score) {}

    /** @param k null 이면 기본값, 범위 밖이면 1..{@value #MAX_K} 로 맞춘다 */
    static List<Hit> rank(List<Entry> entries, String query, Integer k) {
        if (entries.isEmpty() || query == null || query.isBlank()) {
            return List.of();
        }
        int limit = Math.max(1, Math.min(k == null ? DEFAULT_K : k, MAX_K));
        List<TextRetriever.Entry> corpus = IntStream.range(0, entries.size())
                .mapToObj(i -> new TextRetriever.Entry(i, entries.get(i).name(), textOf(entries.get(i))))
                .toList();
        TextRetriever retriever = RetrievalSimulator.buildTextRetriever(corpus, TextRetriever.defaultWeights());
        // 후보 하한을 말뭉치 크기로 준다 — limit 을 넘기면 질의어가 그대로 든 항목이 limit 건 이상일 때 n-gram 으로만
        // 닿는 항목(조사 교착)을 채점하지 않는다. 전부 채점한 뒤 아래에서 limit 으로 자른다.
        return retriever.explain(query, corpus.size(), null).stream()
                .filter(c -> c.score() > 0)
                .map(c -> new Hit(c.label(), entries.get((int) c.id()).description(),
                        Math.round(c.score() * 10_000d) / 10_000d))
                .sorted(Comparator.comparingDouble(Hit::score).reversed().thenComparing(Hit::name))
                .limit(limit)
                .toList();
    }

    private static String textOf(Entry entry) {
        return entry.searchText() == null ? entry.name() : entry.name() + " " + entry.searchText();
    }
}
