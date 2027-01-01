package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever.Entry;

/**
 * Purpose: invariant — Expression 검색은 좁혔든 아니든 trace 기록에 K 와 후보 수를 남기고, 좁힌 검색은 후보를 좁힌
 * Semantic Table 범위를 남긴다. 후보 수는 묶음의 prefilter 와 범위를 거친 것이다. 범위 해석이 실패해 판정 없이 통과시킨
 * 묶음은 범위와 함께 판정 없이 통과시켰다고 남는다 — 범위로 좁힌 것처럼 읽히지 않는다.
 *
 * Rule: SLR-I8
 */
@ExtendWith(MockitoExtension.class)
class ExpressionRetrievalRecordsScopeTest {

    private static final long VERSION = 100L;
    private static final String QUERY = "외화 송금 수수료";
    private static final int K = SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TOP_K;

    @Mock private ExpressionRetrieverLoader expressionRetrieverLoader;
    @Mock private ExpressionScopeResolver expressionScopeResolver;
    @Mock private SettingService settingService;

    private final List<Entry> entries = new ArrayList<>();
    private Map<String, Object> manifest;

    @BeforeEach
    void setUp() throws Exception {
        // 범위(짝수 id) 안 후보가 K 를 넘어야 좁힘이 일어난다. 문서 길이를 달리 해 점수가 갈리게 한다.
        // 본문에 acct 를 안 쓰는 것은 묶음의 토큰 prefilter 를 못 지나 후보에 없다 — 범위 판정은 근거가 없어 남기는
        // 것이라(짝수) prefilter 를 건너뛰고 세면 후보 수가 갈린다.
        List<Map<String, Object>> expressions = new ArrayList<>();
        for (int i = 1; i <= K * 4; i++) {
            boolean usesAcct = i <= K * 3;
            String description = !usesAcct ? "외화 송금 수수료 " + QUERY
                    : (i % 3 == 0 ? "외화 송금 " : "국내 이체 ") + "부가 ".repeat(i % 7) + "항목" + i;
            String body = (usesAcct ? "acct." : "") + "fee_" + i;
            entries.add(new Entry(i, description, body));
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", "fee_" + i);
            m.put("expr", body);
            expressions.add(m);
        }
        manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(Map.of("name", "acct", "columns", List.of())));
        manifest.put("expressions", expressions);

        ExpressionRetriever retriever = new ExpressionRetriever(entries, List.of(), 1.0, 0.0);
        // 좁히지 않는 검색은 retriever 를 부르지 않는다.
        lenient().when(expressionRetrieverLoader.loadForPrompt(VERSION)).thenReturn(retriever);
        lenient().when(expressionScopeResolver.inScopeExpressions(eq(VERSION), anyList(), anyList(), any()))
                .thenAnswer(ExpressionRetrievalRecordsScopeTest::evens);
    }

    @Test
    void narrowedSearchRecordsTheScopeItsCandidatesWereNarrowedTo() {
        when(settingService.resolveExpressionTopK(VERSION)).thenReturn(K);
        AtomicReference<RetrievalOutcome> recorded = new AtomicReference<>();
        new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService)
                .apply(schemaOf("acct"), VERSION, "user-a", QUERY, null, recorded::set);

        RetrievalOutcome outcome = recorded.get();
        assertThat(outcome.narrowed()).isTrue();
        assertThat(outcome.scope()).containsExactly("acct");
        assertThat(outcome.candidates()).isEqualTo(K * 3 / 2);
        assertThat(outcome.unscoped()).isEmpty();
        assertThat(outcome.ranked()).hasSize(K);
    }

    @Test
    void aSearchWhoseScopeFailedToResolveRecordsTheBundleAsUnscoped() {
        when(settingService.resolveExpressionTopK(VERSION)).thenReturn(K);
        when(expressionScopeResolver.inScopeExpressions(eq(VERSION), anyList(), anyList(), any()))
                .thenThrow(new IllegalStateException("semantic table lookup failed"));
        AtomicReference<RetrievalOutcome> recorded = new AtomicReference<>();
        new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService)
                .apply(schemaOf("acct"), VERSION, "user-a", QUERY, null, recorded::set);

        RetrievalOutcome outcome = recorded.get();
        assertThat(outcome.narrowed()).isTrue();
        assertThat(outcome.scope()).as("후보는 acct 묶음의 prefilter 를 거쳤다").containsExactly("acct");
        assertThat(outcome.unscoped()).containsExactly("acct");
        assertThat(outcome.candidates()).isEqualTo(K * 3);
    }

    @Test
    void notNarrowedSearchStillLeavesItsBudgetAndCandidateCount() {
        when(settingService.resolveExpressionTopK(VERSION)).thenReturn(K * 3);
        AtomicReference<RetrievalOutcome> recorded = new AtomicReference<>();
        new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService)
                .apply(schemaOf("acct"), VERSION, "user-a", QUERY, null, recorded::set);

        assertThat(recorded.get().narrowed()).isFalse();
        assertThat(recorded.get().topK()).isEqualTo(K * 3);
        assertThat(recorded.get().candidates()).isEqualTo(K * 3 / 2);
    }

    // 운영 prompt 와 같은 조립 — manifest 에서 선택 semantic table 의 묶음을 만든다.
    private Map<String, Object> schemaOf(String model) {
        return SemanticSchemaBuilder.build(manifest, List.of(model));
    }

    private static List<Map<String, Object>> evens(InvocationOnMock inv) {
        List<Map<String, Object>> in = inv.getArgument(1);
        return in.stream().filter(e -> isEven((String) e.get("expr"))).toList();
    }

    private static boolean isEven(String body) {
        return Integer.parseInt(body.substring(body.lastIndexOf('_') + 1)) % 2 == 0;
    }
}
