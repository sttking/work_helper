package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever.Entry;

/**
 * Purpose: property — 시뮬레이션 ≡ 운영. {@link RetrievalSimulator} 가 계산하는 top-K 는
 *          NL2SQL 프롬프트가 실제로 받는 top-K 와 <b>동일 집합</b>이어야 한다.
 *
 *          <p>이 시뮬레이션의 존재 근거가 "결정론적이라 실행 없이 계산해도 운영과 같다" 는 주장
 *          (시뮬레이터 클래스 주석: "여기 시뮬레이션은 production 과
 *          비트단위 동일") 하나뿐이다. 어긋나는 순간 auto-tune 은 <b>틀린 순위를 최적화
 *          목표로</b> 가중치를 제안하게 되고, 그 오류는 조용하다 — 반영은
 *          성공하고 테스트만 계속 실패한다.
 *          prose spec 으로는 표현 못 하는 정량 등가라 property 로 잠근다.
 *
 *          <p>구체적으로 두 경로가 같은 결과를 내는지 본다:
 *          (1) {@link ExpressionRetrievalApplier#apply} 가 schemaMap 에 남기는 expression 집합
 *          (2) {@link ExpressionRetriever#explain} 의 rank ≤ K 집합 (시뮬레이터가 보는 값)
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: SLR-C18
 */
@ExtendWith(MockitoExtension.class)
class RetrievalSimulatorParityTest {

    private static final long VERSION_ID = 100L;
    private static final String USER_ID = "user-a";
    private static final String QUERY = "외화 송금 수수료";
    private static final int TOP_K = 5;

    @Mock
    private ExpressionRetrieverLoader expressionRetrieverLoader;

    @Mock
    private ExpressionScopeResolver expressionScopeResolver;

    @Mock
    private SettingService settingService;

    @Test
    @DisplayName("explain 의 rank<=K 집합 == applier 가 프롬프트에 남기는 expression 집합")
    void explainTopKMatchesWhatPromptReceives() {
        // Given: 운영 retriever 와 동일 인스턴스를 두 경로가 공유
        List<Entry> entries = fixture();
        ExpressionRetriever retriever = new ExpressionRetriever(entries, List.of(), 1.0, 0.0);
        when(expressionRetrieverLoader.loadForPrompt(VERSION_ID)).thenReturn(retriever);
        when(settingService.resolveExpressionTopK(VERSION_ID)).thenReturn(TOP_K);

        // When: (1) 운영 경로 — 프롬프트 schemaMap 이 실제로 받는 집합
        ExpressionRetrievalApplier applier = new ExpressionRetrievalApplier(
                expressionRetrieverLoader, expressionScopeResolver, settingService);
        Map<String, Object> schema = schemaFromEntries(entries);
        applier.apply(schema, VERSION_ID, USER_ID, QUERY);
        Set<String> promptBodies = bodiesOf(schema);

        // When: (2) 시뮬레이터 경로 — explain 의 rank <= K
        Set<String> simulatedBodies = retriever.explain(QUERY, TOP_K, null).stream()
                .filter(c -> c.rank() <= TOP_K)
                .map(c -> retriever.exprBodyOf(c.expressionId()))
                .collect(Collectors.toSet());

        // Then
        assertThat(simulatedBodies).isNotEmpty();
        assertThat(simulatedBodies).isEqualTo(promptBodies);
    }

    @Test
    @DisplayName("explain 의 앞 K 개는 searchTopN 과 순위·점수까지 일치")
    void explainPrefixMatchesSearchTopN() {
        List<Entry> entries = fixture();
        ExpressionRetriever retriever = new ExpressionRetriever(entries, List.of(), 1.0, 0.0);

        List<ExpressionRetriever.SearchResult> top = retriever.searchTopN(QUERY, TOP_K, null);
        List<ExpressionRetriever.ScoredCandidate> explained = retriever.explain(QUERY, TOP_K, null);

        assertThat(top).hasSize(TOP_K);
        for (int i = 0; i < top.size(); i++) {
            assertThat(explained.get(i).expressionId()).isEqualTo(top.get(i).expressionId());
            assertThat(explained.get(i).rank()).isEqualTo(top.get(i).rank());
            assertThat(explained.get(i).score()).isEqualTo(top.get(i).score());
        }
    }

    @Test
    @DisplayName("explain 은 top-K 밖으로 밀린 expression 의 순위도 돌려준다 (searchTopN 은 못 봄)")
    void explainExposesRanksBeyondTopK() {
        List<Entry> entries = fixture();
        ExpressionRetriever retriever = new ExpressionRetriever(entries, List.of(), 1.0, 0.0);

        List<ExpressionRetriever.ScoredCandidate> explained = retriever.explain(QUERY, TOP_K, null);

        assertThat(explained.size()).isGreaterThan(TOP_K);
        assertThat(explained).extracting(ExpressionRetriever.ScoredCandidate::rank)
                .startsWith(1, 2, 3, 4, 5);
    }

    @Test
    @DisplayName("description 을 갈아끼운 probe 는 같은 가중치를 쓰고, 보강된 문구가 순위를 끌어올린다")
    void probeKeepsWeightsAndReflectsDescriptionChange() {
        // Given: 대상은 질문 토큰을 하나도 안 가진 description
        List<Entry> entries = fixture();
        ExpressionRetriever retriever = new ExpressionRetriever(entries, List.of(), 1.0, 0.0);
        long targetId = 42L;
        Integer baseRank = rankOf(retriever.explain(QUERY, TOP_K, null), targetId);

        // When: 질문 토큰을 담은 description 으로 probe
        ExpressionRetriever probe = retriever.withEntries(RetrievalSimulator.withDescriptionOverride(
                entries, targetId, "외화 송금 수수료 계산"));
        Integer probeRank = rankOf(probe.explain(QUERY, TOP_K, null), targetId);

        // Then
        assertThat(baseRank).isNotNull();
        assertThat(probeRank).isNotNull();
        assertThat(probeRank).isLessThan(baseRank);
        assertThat(probeRank).isLessThanOrEqualTo(TOP_K);
        // probe 는 entry 만 교체 — corpus 크기(=가중치 substrate)는 그대로
        assertThat(probe.corpusSize()).isEqualTo(retriever.corpusSize());
    }

    @Test
    @DisplayName("matchedTokens 는 질문 토큰 중 그 expression corpus 에 실제로 있는 것만")
    void matchedTokensExplainTheScore() {
        List<Entry> entries = List.of(
                new Entry(1L, "외화 송금 수수료 계산", "body_1"),
                new Entry(2L, "국내 이체 한도", "body_2"));
        ExpressionRetriever retriever = new ExpressionRetriever(entries, List.of(), 1.0, 0.0);

        List<ExpressionRetriever.ScoredCandidate> explained = retriever.explain(QUERY, 2, null);

        ExpressionRetriever.ScoredCandidate first = explained.stream()
                .filter(c -> c.expressionId() == 1L).findFirst().orElseThrow();
        ExpressionRetriever.ScoredCandidate second = explained.stream()
                .filter(c -> c.expressionId() == 2L).findFirst().orElseThrow();
        assertThat(first.matchedTokens()).containsExactlyInAnyOrder("외화", "송금", "수수료");
        assertThat(second.matchedTokens()).isEmpty();
    }

    // ── fixture ─────────────────────────────────────────────────────

    /** 질문과 겹치는 것 2건 + 무관한 것 48건. 대상(42번)은 질문 토큰이 없다. */
    private static List<Entry> fixture() {
        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry(1L, "외화 송금 수수료 계산", "body_1"));
        entries.add(new Entry(2L, "외화 환율 변환", "body_2"));
        for (int i = 3; i <= 50; i++) {
            entries.add(new Entry((long) i, "topic " + i, "body_" + i));
        }
        return entries;
    }

    private static Integer rankOf(List<ExpressionRetriever.ScoredCandidate> ranked, long id) {
        return ranked.stream().filter(c -> c.expressionId() == id)
                .map(ExpressionRetriever.ScoredCandidate::rank).findFirst().orElse(null);
    }

    private static Map<String, Object> schemaFromEntries(List<Entry> entries) {
        List<Map<String, Object>> expressions = new ArrayList<>();
        for (Entry e : entries) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("expr", e.exprBody());
            m.put("description", e.description());
            expressions.add(m);
        }
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("expressions", expressions);
        return schema;
    }

    @SuppressWarnings("unchecked")
    private static Set<String> bodiesOf(Map<String, Object> schema) {
        return ((List<Map<String, Object>>) schema.get("expressions")).stream()
                .map(m -> (String) m.get("expr"))
                .collect(Collectors.toSet());
    }
}
