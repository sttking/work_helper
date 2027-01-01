package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever.Entry;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever.SearchResult;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever.WeightedStrategy;
import com.daquv.quvi.service.sl.similarity.NgramJaccardStrategy;
import com.daquv.quvi.service.sl.similarity.TokenSetJaccardStrategy;

/**
 * Purpose: invariant — 외부 vector DB 의존 없이 in-memory + Java stdlib 로 돌며,
 *          retrieval-only 다(LLM judgment 없음):
 *          `ExpressionRetriever` 의 retrieval contract:
 *          (1) **빈 corpus → 빈 결과** (NPE 아님),
 *          (2) **관련 description top-1**: 사용자 query 의 token 과 description token overlap
 *              으로 ranking — "fuzzy 매칭" 의 핵심,
 *          (3) **scope filter**: out-of-scope entry 는 result 에서 제외 (caller 가 model
 *              retrieval 후 expression scope 좁히는 use case),
 *          (4) **pairwise strategy 가중치 결합**: BM25 (corpus 빈도) + TokenSetJaccard / Ngram
 *              (pairwise) 가중 합산. 6 similarity strategy 직교 신호의 retriever 측 결합 점,
 *          (5) **topK 제한**: 후보 < topK 면 후보 수만큼만,
 *          (6) **rank 1-based**: result.rank() 가 1부터 (사용자 인터페이스 정합),
 *          (7) **searchTopNExprBodies scope**: allowedBodies 안에서만 top-K — out-of-scope 픽
 *              으로 K 깎이지 않음 (LLM judgment 입력의 안정성 보장),
 *          (8) **evalCasesText corpus enrichment**: description 에 없는 token 도 evalCasesText
 *              에서 가져와 BM25 corpus 에 포함 (gold SQL 의 자연어 question 이 retrieval
 *              signal 로 작동 — ground truth 가 inference 까지 흘러감),
 *          (9) **backward-compat**: evalCasesText 비어도 description 만으로 동작.
 *          (10) **property**: scope 안 검색 결과 크기는 min(K, scope 크기) — 확장 여부를 scope 적용 뒤
 *              개수로 판정하므로 전체 corpus 매칭 수와 무관.
 *          본 retrieval 의 정확도가 NL2SQL prompt 의 expression candidate quality 를 결정.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: SLR-C1, SLR-C2
 */
public class ExpressionRetrieverTest {

    @Test
    @DisplayName("빈 corpus 는 빈 결과")
    public void emptyCorpusReturnsEmpty() {
        ExpressionRetriever retriever = new ExpressionRetriever(
                List.of(), List.of(), 1.0, 0.0);
        assertThat(retriever.searchTopN("아무거나", 10)).isEmpty();
    }

    @Test
    @DisplayName("관련 description 이 top-1 으로 반환됨")
    public void mostRelevantEntryRanksFirst() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금 수수료 계산", "amount * 0.001"),
                new Entry(2L, "주식 거래 수수료 합계", "sum(fee)"),
                new Entry(3L, "고객 계좌 정보 조회", "select * from accounts"));
        ExpressionRetriever retriever = new ExpressionRetriever(
                entries, List.of(), 1.0, 0.0);

        List<SearchResult> results = retriever.searchTopN("외화 송금 수수료가 얼마야", 3);

        assertThat(results).hasSize(3);
        assertThat(results.get(0).expressionId()).isEqualTo(1L);
        assertThat(results.get(0).rank()).isEqualTo(1);
    }

    @Test
    @DisplayName("scope 밖의 entry 는 결과에서 제외")
    public void scopeFiltersCandidates() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금", "x"),
                new Entry(2L, "주식 거래", "y"),
                new Entry(3L, "외화 환율", "z"));
        ExpressionRetriever retriever = new ExpressionRetriever(
                entries, List.of(), 1.0, 0.0);

        List<SearchResult> results = retriever.searchTopN(
                "외화", 5, Set.of(2L, 3L));

        // 1L (외화 송금) 은 scope 밖이므로 결과에 없어야 함.
        // 2L, 3L 은 score 정렬에 따라 둘 다 또는 일부만 포함될 수 있음.
        assertThat(results).extracting(SearchResult::expressionId).doesNotContain(1L);
        assertThat(results.get(0).expressionId()).isEqualTo(3L);
    }

    @Test
    @DisplayName("pairwise strategy 가중치도 적용됨")
    public void pairwiseStrategyContributes() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금 수수료", "x"),
                new Entry(2L, "외화 환전 수수료", "y"));
        ExpressionRetriever retriever = new ExpressionRetriever(
                entries,
                List.of(
                        new WeightedStrategy(new TokenSetJaccardStrategy(), 0.5),
                        new WeightedStrategy(new NgramJaccardStrategy(), 0.5)),
                1.0,
                1.0);

        List<SearchResult> results = retriever.searchTopN("외화 송금", 2);
        assertThat(results.get(0).expressionId()).isEqualTo(1L);
        assertThat(results.get(0).score()).isGreaterThan(results.get(1).score());
    }

    @Test
    @DisplayName("topK 보다 후보가 적으면 후보 수만큼만 반환")
    public void topKLimitedByCandidates() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금", "x"),
                new Entry(2L, "외화 환전", "y"));
        ExpressionRetriever retriever = new ExpressionRetriever(
                entries, List.of(), 1.0, 0.0);

        List<SearchResult> results = retriever.searchTopN("외화", 10);
        assertThat(results).hasSize(2);
    }

    @Test
    @DisplayName("rank 는 1-based 로 부여됨")
    public void ranksAreOneBased() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금 수수료", "x"),
                new Entry(2L, "외화 환전 수수료", "y"),
                new Entry(3L, "외화 환율", "z"));
        ExpressionRetriever retriever = new ExpressionRetriever(
                entries, List.of(), 1.0, 0.0);

        List<SearchResult> results = retriever.searchTopN("외화 수수료", 3);
        assertThat(results).extracting(SearchResult::rank)
                .containsExactly(1, 2, 3);
    }

    @Test
    @DisplayName("searchTopNExprBodies: body scope 안에서만 top-K — out-of-scope 픽으로 K 가 깎이지 않음")
    public void exprBodyScopeKeepsKFull() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금", "body-out-1"),
                new Entry(2L, "외화 환전", "body-out-2"),
                new Entry(3L, "외화 환율", "body-in-1"),
                new Entry(4L, "외화 거래", "body-in-2"),
                new Entry(5L, "외화 수수료", "body-in-3"));
        ExpressionRetriever retriever = new ExpressionRetriever(
                entries, List.of(), 1.0, 0.0);

        Set<String> allowed = Set.of("body-in-1", "body-in-2", "body-in-3");
        Set<String> bodies = retriever.searchTopNExprBodies("외화", 3, allowed);

        assertThat(bodies).hasSize(3);
        assertThat(bodies).containsExactlyInAnyOrder("body-in-1", "body-in-2", "body-in-3");
    }

    @Test
    @DisplayName("searchTopNExprBodies: scope 안 token 매칭이 K 보다 적어도 scope 안 K 개가 실린다 (corpus 전체로는 K 이상 매칭)")
    public void exprBodyScopeFillsKWhenOnlyCorpusWideMatchesExceedK() {
        List<Entry> entries = new ArrayList<>();
        Set<String> allowed = new HashSet<>();
        // 1..30 은 "외화" 를 가진다. 그중 scope 안은 3개뿐이고, scope 안 나머지 17개는 매칭이 없다.
        for (int i = 1; i <= 100; i++) {
            boolean matches = i <= 30;
            boolean inScope = (i <= 3) || (i >= 31 && i <= 47);
            entries.add(new Entry(i, matches ? "외화 송금 유형" + i : "주식 거래 종류" + i, "body-" + i));
            if (inScope) {
                allowed.add("body-" + i);
            }
        }
        assertThat(allowed).hasSize(20);
        ExpressionRetriever retriever = new ExpressionRetriever(entries, List.of(), 1.0, 0.0);

        Set<String> bodies = retriever.searchTopNExprBodies("외화", 10, allowed);

        assertThat(bodies).hasSize(Math.min(10, allowed.size()));
        assertThat(allowed).containsAll(bodies);
    }

    @Test
    @DisplayName("searchTopNExprBodies: allowedBodies=null 은 전체 corpus 위에서 top-K (기존 동작)")
    public void exprBodyScopeNullEquivalentToFullCorpus() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금", "x"),
                new Entry(2L, "주식 거래", "y"));
        ExpressionRetriever retriever = new ExpressionRetriever(
                entries, List.of(), 1.0, 0.0);

        Set<String> bodies = retriever.searchTopNExprBodies("외화", 2, null);
        assertThat(bodies).containsExactlyInAnyOrder("x", "y");
    }

    @Test
    @DisplayName("searchTopNExprBodies: allowedBodies=empty 은 빈 결과")
    public void exprBodyScopeEmptyReturnsEmpty() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금", "x"));
        ExpressionRetriever retriever = new ExpressionRetriever(
                entries, List.of(), 1.0, 0.0);

        Set<String> bodies = retriever.searchTopNExprBodies("외화", 5, Set.of());
        assertThat(bodies).isEmpty();
    }

    @Test
    @DisplayName("evalCasesText 만 token 을 가진 entry 도 BM25 corpus 에 포함되어 매칭됨")
    public void evalCasesTextEnrichesBm25Corpus() {
        // description 만으로는 "외화" token 이 entry 1 에 없지만, evalCasesText 에 들어가 있으면
        // BM25 corpus 에서 매칭되어야 한다. entry 2 는 description 에도 evalCasesText 에도
        // "외화" 가 없어 매칭이 아예 안 됨.
        List<Entry> entries = List.of(
                new Entry(1L, "수수료 계산", "amount * 0.001", "외화 송금 수수료가 얼마야"),
                new Entry(2L, "주식 거래 합계", "sum(fee)", ""));
        ExpressionRetriever retriever = new ExpressionRetriever(
                entries, List.of(), 1.0, 0.0);

        List<SearchResult> results = retriever.searchTopN("외화 송금", 5);

        assertThat(results).isNotEmpty();
        assertThat(results.get(0).expressionId()).isEqualTo(1L);
        // entry 2 는 corpus 에 "외화" / "송금" token 이 없어 BM25 점수 0 — top 자리 차지 못함.
        assertThat(results.get(0).score()).isGreaterThan(0.0);
    }

    @Test
    @DisplayName("evalCasesText 가 비어 있어도 description 만으로 동작 (backward-compat)")
    public void emptyEvalCasesTextFallsBackToDescriptionOnly() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금 수수료", "x", ""),
                new Entry(2L, "주식 거래 수수료", "y", ""));
        ExpressionRetriever retriever = new ExpressionRetriever(
                entries, List.of(), 1.0, 0.0);

        List<SearchResult> results = retriever.searchTopN("외화 송금", 2);
        assertThat(results.get(0).expressionId()).isEqualTo(1L);
    }
}
