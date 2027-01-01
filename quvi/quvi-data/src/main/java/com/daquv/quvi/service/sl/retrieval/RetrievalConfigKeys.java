package com.daquv.quvi.service.sl.retrieval;

/**
 * Retrieval 매개변수 키 컨벤션 (dot-namespace).
 *
 * <p>새 알고리즘 / 새 매개변수가 추가될 때 본 클래스에 상수만 추가하면 된다. 키 자체는
 * free string 이므로 DB schema 변경 불필요 — {@code quvi_retrieval_config} 에 row 추가.
 * 단 retriever 가 읽는 키만 둔다 — 읽는 곳 없는 키는 저장해도 아무것도 바뀌지 않는다.
 *
 * <p>저장 의미는 domain 별로 다를 수 있다. 예: {@link #WEIGHT_BM25} 는 expression / semantic table
 * domain 모두에서 BM25 retriever-level scoring 의 가중치를 의미.
 */
public final class RetrievalConfigKeys {

    private RetrievalConfigKeys() {}

    // --- retriever-level scoring 가중치 ---
    public static final String WEIGHT_BM25 = "weight.bm25";

    // --- pairwise weighted sum 비중 (BM25 대비) ---
    public static final String WEIGHT_PAIRWISE_SUM = "weight.pairwise_sum";

    // --- pairwise SimilarityStrategy 가중치 (합산 안에서의 비중) ---
    public static final String WEIGHT_TOKEN_SET_JACCARD = "weight.token_set_jaccard";
    public static final String WEIGHT_NGRAM_JACCARD = "weight.ngram_jaccard";
}
