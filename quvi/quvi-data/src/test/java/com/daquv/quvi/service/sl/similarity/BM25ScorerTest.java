package com.daquv.quvi.service.sl.similarity;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Purpose: property — `BM25Scorer` 알고리즘 contract:
 *          (1) 빈 corpus → 항상 0,
 *          (2) query 와 매칭되는 doc 이 비매칭 doc 보다 높은 점수,
 *          (3) **모든 doc 에 등장하는 term 은 IDF ≈ 0 으로 영향 적음** (BM25 의 핵심
 *              차별화 — 흔한 term 의 noise 감소),
 *          (4) 매칭 없으면 0,
 *          (5) 잘못된 docId (음수 / 범위 초과) → 0.
 *          ExpressionRetriever 에서 corpus-level 빈도 보정에 사용.
 *          (CLAUDE.md `Testing > Test purpose`)
 */
public class BM25ScorerTest {

    @Test
    @DisplayName("빈 corpus 는 항상 0")
    public void emptyCorpusReturnsZero() {
        BM25Scorer scorer = new BM25Scorer(List.of());
        assertThat(scorer.score(List.of("x"), 0)).isEqualTo(0.0);
    }

    @Test
    @DisplayName("매칭되는 query 가 매칭 안 되는 doc 보다 점수 높음")
    public void matchingDocScoresHigher() {
        List<List<String>> corpus = List.of(
                List.of("외화", "송금", "수수료"),
                List.of("주식", "거래", "수수료"),
                List.of("고객", "정보", "조회"));
        BM25Scorer scorer = new BM25Scorer(corpus);
        List<String> query = List.of("외화", "송금");

        double d0 = scorer.score(query, 0);
        double d1 = scorer.score(query, 1);
        double d2 = scorer.score(query, 2);

        assertThat(d0).isGreaterThan(d1);
        assertThat(d0).isGreaterThan(d2);
    }

    @Test
    @DisplayName("흔한 term 은 IDF 가중치가 낮아 영향 적음")
    public void commonTermHasLowerIdf() {
        // "수수료" 가 모든 doc 에 등장 → IDF ≈ 0
        // "외화" 는 1개 doc 만 → IDF 높음
        List<List<String>> corpus = List.of(
                List.of("외화", "수수료"),
                List.of("주식", "수수료"),
                List.of("부동산", "수수료"));
        BM25Scorer scorer = new BM25Scorer(corpus);

        double rareTermScore = scorer.score(List.of("외화"), 0);
        double commonTermScore = scorer.score(List.of("수수료"), 0);

        assertThat(rareTermScore).isGreaterThan(commonTermScore);
    }

    @Test
    @DisplayName("매칭 없으면 0")
    public void noMatchScoresZero() {
        BM25Scorer scorer = new BM25Scorer(List.of(List.of("a", "b")));
        assertThat(scorer.score(List.of("c", "d"), 0)).isEqualTo(0.0);
    }

    @Test
    @DisplayName("잘못된 docId 는 0")
    public void invalidDocIdReturnsZero() {
        BM25Scorer scorer = new BM25Scorer(List.of(List.of("a")));
        assertThat(scorer.score(List.of("a"), -1)).isEqualTo(0.0);
        assertThat(scorer.score(List.of("a"), 5)).isEqualTo(0.0);
    }
}
