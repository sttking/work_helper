package com.daquv.quvi.service.sl.retrieval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import com.daquv.quvi.service.SettingService;
import com.daquv.quvi.service.sl.retrieval.ExpressionRetriever.Entry;

import static com.daquv.quvi.fixture.JsonMaps.listAt;

/**
 * Purpose: invariant — catalog 는 scale 에 따라 hybrid 로 노출된다 — 작은 domain 은 prompt 에
 *          통째, 큰 domain 은 retrieval 로 좁힌다. 그 *gate* 구현:
 *          `ExpressionRetrievalApplier.apply` 는 retrieval 비용을 피하는 **4-level early-exit**:
 *          (1) **versionId null** → retriever 호출 없이 skip (caller 가 main scope vs branch
 *              결정을 안 한 상태이거나 retrieval 비활성),
 *          (2) **expression count ≤ topK** → 작은 domain 은 catalog 통째 prompt 에 (hybrid 의
 *              "작은 domain → 전체 노출" branch),
 *          (3) **query 비어 있으면** skip (사용자 입력 없으면 retrieval 무의미),
 *          (4) **corpus 비어 있으면** skip (loader 가 빈 retriever 반환해도 NPE 아님).
 *          본 gate 가 깨지면 작은 domain 에서도 불필요한 retrieval 호출로 LLM prompt 가 catalog
 *          subset 만 받음 → 사용자가 expression 을 못 찾는 false-negative.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: SLR-A4, SLR-I1, SLR-I4
 */
@ExtendWith(MockitoExtension.class)
class ExpressionRetrievalApplierTest {

    @Mock
    private ExpressionRetrieverLoader expressionRetrieverLoader;

    @Mock
    private ExpressionScopeResolver expressionScopeResolver;

    @Mock
    private SettingService settingService;

    @Test
    @DisplayName("versionId 가 null 이면 retriever 호출 없이 skip")
    void skipsWhenVersionIdIsNull() {
        ExpressionRetrievalApplier applier =
                new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService);
        Map<String, Object> schema = schemaWith(50);

        applier.apply(schema, null, "user-a", "외화 송금");

        assertExpressionCount(schema, 50);
        verifyNoInteractions(expressionRetrieverLoader);
        verifyNoInteractions(settingService);
    }

    @Test
    @DisplayName("expression 수가 topK 이하면 retriever 호출 없이 skip")
    void skipsWhenCountAtOrBelowTopK() {
        ExpressionRetrievalApplier applier =
                new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService);
        when(settingService.resolveExpressionTopK(100L)).thenReturn(SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TOP_K);
        Map<String, Object> schema = schemaWith(20);

        applier.apply(schema, 100L, "user-a", "외화 송금");

        assertExpressionCount(schema, 20);
        verifyNoInteractions(expressionRetrieverLoader);
    }

    @Test
    @DisplayName("query 가 비어 있으면 retriever 호출 없이 skip")
    void skipsWhenQueryEmpty() {
        ExpressionRetrievalApplier applier =
                new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService);
        Map<String, Object> schema = schemaWith(50);

        applier.apply(schema, 100L, "user-a", "");

        assertExpressionCount(schema, 50);
        verifyNoInteractions(expressionRetrieverLoader);
    }

    @Test
    @DisplayName("corpus 가 비어 있으면 retrieval 결과 반영 안 됨")
    void skipsWhenCorpusEmpty() {
        ExpressionRetrievalApplier applier =
                new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService);
        ExpressionRetriever emptyRetriever = new ExpressionRetriever(
                List.of(), List.of(), 1.0, 0.0);
        when(expressionRetrieverLoader.loadForPrompt(100L)).thenReturn(emptyRetriever);

        Map<String, Object> schema = schemaWith(50);
        applier.apply(schema, 100L, "user-a", "외화 송금");

        assertExpressionCount(schema, 50);
    }

    @Test
    @DisplayName("expression 수가 topK 초과 + 정상 query → 그 version 의 expression top-K 만큼 압축")
    void compressesAboveTopKUsingSettingTopK() {
        ExpressionRetrievalApplier applier =
                new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService);

        List<Entry> entries = new ArrayList<>();
        entries.add(new Entry(1L, "외화 송금 수수료 계산", "expr_body_1"));
        entries.add(new Entry(2L, "외화 환율 변환", "expr_body_2"));
        for (int i = 3; i <= 50; i++) {
            entries.add(new Entry((long) i, "topic " + i, "expr_body_" + i));
        }
        ExpressionRetriever retriever =
                new ExpressionRetriever(entries, List.of(), 1.0, 0.0);
        when(expressionRetrieverLoader.loadForPrompt(100L)).thenReturn(retriever);

        when(settingService.resolveExpressionTopK(100L)).thenReturn(5);

        Map<String, Object> schema = schemaFromEntries(entries);
        applier.apply(schema, 100L, "user-a", "외화 송금 수수료");

        List<Map<String, Object>> expressions = listAt(schema, "expressions");
        assertThat(expressions.size()).isLessThanOrEqualTo(5);
        assertThat(expressions).extracting(e -> e.get("expr")).contains("expr_body_1");
    }

    @Test
    @DisplayName("version 이 K 를 정하지 않았으면 SettingService 가 주는 기본 K(30)로 압축")
    void usesDefaultTopKWhenSettingNull() {
        ExpressionRetrievalApplier applier =
                new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService);

        List<Entry> entries = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            entries.add(new Entry((long) i, "topic " + i, "expr_body_" + i));
        }
        ExpressionRetriever retriever =
                new ExpressionRetriever(entries, List.of(), 1.0, 0.0);
        when(expressionRetrieverLoader.loadForPrompt(100L)).thenReturn(retriever);

        when(settingService.resolveExpressionTopK(100L)).thenReturn(SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TOP_K);

        Map<String, Object> schema = schemaFromEntries(entries);
        applier.apply(schema, 100L, "user-a", "외화 송금");

        List<Map<String, Object>> expressions = listAt(schema, "expressions");
        assertThat(expressions.size())
                .isLessThanOrEqualTo(SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TOP_K);
    }

    @Test
    @DisplayName("retriever corpus 가 schemaMap 보다 넓어도 결과는 정확히 topK — scope 정렬 보장")
    void compressedSizeEqualsTopKWhenCorpusWiderThanSchema() {
        ExpressionRetrievalApplier applier =
                new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService);

        // 회귀 가드: out-of-scope description 이 query 와 더 잘 매칭되도록 설계 —
        // scope 무관하게 top-K 후 교집합을 취하면 결과가 K 보다 작아짐.
        List<Entry> corpus = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            corpus.add(new Entry((long) i, "외화", "in-scope-body-" + i));
        }
        for (int i = 16; i <= 30; i++) {
            corpus.add(new Entry((long) i, "외화 송금 수수료 계산", "out-of-scope-body-" + i));
        }
        ExpressionRetriever retriever =
                new ExpressionRetriever(corpus, List.of(), 1.0, 0.0);
        when(expressionRetrieverLoader.loadForPrompt(100L)).thenReturn(retriever);

        when(settingService.resolveExpressionTopK(100L)).thenReturn(10);

        Map<String, Object> schema = new LinkedHashMap<>();
        List<Map<String, Object>> exprs = new ArrayList<>();
        for (int i = 1; i <= 15; i++) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("expr", "in-scope-body-" + i);
            m.put("description", "외화");
            exprs.add(m);
        }
        schema.put("expressions", exprs);

        applier.apply(schema, 100L, "user-a", "외화 송금 수수료");

        List<Map<String, Object>> filtered = listAt(schema, "expressions");
        assertThat(filtered).hasSize(10);
        assertThat(filtered).allMatch(e -> ((String) e.get("expr")).startsWith("in-scope-body-"));
    }

    @Test
    @DisplayName("Setting 조회 실패 시 default top-K 로 진행")
    void recoversFromSettingFailure() {
        ExpressionRetrievalApplier applier =
                new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService);

        List<Entry> entries = new ArrayList<>();
        for (int i = 1; i <= 50; i++) {
            entries.add(new Entry((long) i, "topic " + i, "expr_body_" + i));
        }
        ExpressionRetriever retriever =
                new ExpressionRetriever(entries, List.of(), 1.0, 0.0);
        when(expressionRetrieverLoader.loadForPrompt(100L)).thenReturn(retriever);
        when(settingService.resolveExpressionTopK(anyLong()))
                .thenThrow(new RuntimeException("setting load failed"));

        Map<String, Object> schema = schemaFromEntries(entries);
        applier.apply(schema, 100L, "user-a", "외화");

        List<Map<String, Object>> expressions = listAt(schema, "expressions");
        assertThat(expressions.size())
                .isLessThanOrEqualTo(SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TOP_K);
    }

    private static Map<String, Object> schemaWith(int count) {
        Map<String, Object> schema = new LinkedHashMap<>();
        List<Map<String, Object>> expressions = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            Map<String, Object> e = new LinkedHashMap<>();
            e.put("expr", "expr_body_" + i);
            e.put("description", "desc " + i);
            expressions.add(e);
        }
        schema.put("expressions", expressions);
        return schema;
    }

    private static Map<String, Object> schemaFromEntries(List<Entry> entries) {
        Map<String, Object> schema = new LinkedHashMap<>();
        List<Map<String, Object>> expressions = new ArrayList<>(entries.size());
        for (Entry e : entries) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("expr", e.exprBody());
            m.put("description", e.description());
            expressions.add(m);
        }
        schema.put("expressions", expressions);
        return schema;
    }

    @SuppressWarnings("unchecked")
    private static void assertExpressionCount(Map<String, Object> schema, int expected) {
        assertThat((List<Map<String, Object>>) schema.get("expressions")).hasSize(expected);
    }
}
