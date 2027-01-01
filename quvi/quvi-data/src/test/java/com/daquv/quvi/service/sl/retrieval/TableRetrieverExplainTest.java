package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sl.retrieval.TableRetriever.Entry;
import com.daquv.quvi.service.sl.retrieval.TableRetriever.ScoredCandidate;
import com.daquv.quvi.service.sl.retrieval.TableRetriever.SearchResult;

/**
 * Purpose: property — {@link TableRetriever#searchTopN} 는 {@link TableRetriever#explain} 의
 *          앞 K 개와 <b>tableId·rank·score 까지 동일</b>해야 한다.
 *
 *          <p>운영자 retrieval 미리보기 표면이 model domain 의 "왜 이 등수인지"를 보여주려고
 *          {@code explain} 을 새로 도입하면서 {@code searchTopN} 을 그 위임으로 리팩터했다.
 *          둘이 갈리는 순간 미리보기 순위와 실제 Schema Linking 입력 후보가 어긋난다 —
 *          prose 로는 표현 못 하는 정량 등가라 property 로 잠근다.
 *          (CLAUDE.md {@code Testing > Test purpose})
 *
 * Rule: SLR-C1
 */
class TableRetrieverExplainTest {

    private static final String QUERY = "외화 송금 수수료";
    private static final int TOP_K = 5;

    @Test
    @DisplayName("explain 의 앞 K 개는 searchTopN 과 tableId·rank·score 까지 일치")
    void explainPrefixMatchesSearchTopN() {
        TableRetriever retriever = new TableRetriever(fixture(), List.of(), 1.0, 0.0);

        List<SearchResult> top = retriever.searchTopN(QUERY, TOP_K, null);
        List<ScoredCandidate> explained = retriever.explain(QUERY, TOP_K, null);

        assertThat(top).hasSize(TOP_K);
        for (int i = 0; i < top.size(); i++) {
            assertThat(explained.get(i).tableId()).isEqualTo(top.get(i).tableId());
            assertThat(explained.get(i).rank()).isEqualTo(top.get(i).rank());
            assertThat(explained.get(i).score()).isEqualTo(top.get(i).score());
        }
    }

    @Test
    @DisplayName("범위가 좁으면 범위 안 매칭이 K 보다 적을 때 범위 안에서 K 개까지 채운다 — 전체 corpus 의 매칭 수로 확장을 끄지 않는다")
    void scopeDecidesTheExpansionNotTheWholeCorpus() {
        List<Entry> entries = new ArrayList<>();
        for (long id = 1; id <= 5; id++) {
            entries.add(new Entry(id, "외화" + id, "외화 송금 수수료 " + id));
        }
        for (long id = 6; id <= 8; id++) {
            entries.add(new Entry(id, "국내" + id, "국내 이체 한도 " + id));
        }
        TableRetriever retriever = new TableRetriever(entries, List.of(), 1.0, 0.0);

        List<SearchResult> top = retriever.searchTopN("외화 송금 수수료", 3, Set.of(6L, 7L, 8L));

        assertThat(top).extracting(SearchResult::tableId).containsExactlyInAnyOrder(6L, 7L, 8L);
    }

    @Test
    @DisplayName("explain 은 top-K 밖으로 밀린 model 의 순위도 돌려준다 (searchTopN 은 못 봄)")
    void explainExposesRanksBeyondTopK() {
        TableRetriever retriever = new TableRetriever(fixture(), List.of(), 1.0, 0.0);

        List<ScoredCandidate> explained = retriever.explain(QUERY, TOP_K, null);

        assertThat(explained.size()).isGreaterThan(TOP_K);
        assertThat(explained).extracting(ScoredCandidate::rank).startsWith(1, 2, 3, 4, 5);
    }

    @Test
    @DisplayName("bm25Part + pairwisePart 는 score 를 구성하고, matchedTokens 는 실제 corpus 매칭만")
    void breakdownExplainsTheScore() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화송금", "외화 송금 수수료 계산"),
                new Entry(2L, "국내이체", "국내 이체 한도"));
        TableRetriever retriever = new TableRetriever(entries, List.of(), 1.0, 0.5);

        List<ScoredCandidate> explained = retriever.explain(QUERY, 2, null);

        ScoredCandidate first = explained.stream().filter(c -> c.tableId() == 1L).findFirst().orElseThrow();
        ScoredCandidate second = explained.stream().filter(c -> c.tableId() == 2L).findFirst().orElseThrow();
        assertThat(first.score()).isEqualTo(first.bm25Part() + first.pairwisePart());
        assertThat(first.matchedTokens()).containsExactlyInAnyOrder("외화", "송금", "수수료");
        assertThat(second.matchedTokens()).isEmpty();
    }

    /** 질문과 겹치는 것 2건 + 무관한 것 48건. */
    private static List<Entry> fixture() {
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry(1L, "m1", "외화 송금 수수료 계산"));
        entries.add(new Entry(2L, "m2", "외화 환율 변환"));
        for (int i = 3; i <= 50; i++) {
            entries.add(new Entry((long) i, "m" + i, "topic " + i));
        }
        return entries;
    }
}
