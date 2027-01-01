package com.daquv.quvi.service.sl.retrieval;

import static com.daquv.quvi.fixture.JsonMaps.listAt;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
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

import com.daquv.quvi.agent.nl2sql.prompt.SemanticSchemaBuilder;
import com.daquv.quvi.service.SettingService;

/**
 * Purpose: invariant — SQL 분석으로 좁힌 뒤에도 묶음은 호출을 따라 넓어진다: 남은 expression 이 {@code EXPRESSION('name')}
 *          으로 부르는 것과 그것을 부르는 것은 다른 테이블을 써도 묶음에 남고, 호출로 닿지 않는 누출만 빠진다.
 *
 * Rule: SL-I54
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("GetTableSchema — SQL 분석으로 좁힌 뒤 호출로 넓히기")
class ExpressionRetrievalApplierCallWideningTest {

    @Mock
    private ExpressionRetrieverLoader expressionRetrieverLoader;

    @Mock
    private ExpressionScopeResolver expressionScopeResolver;

    @Mock
    private SettingService settingService;

    private static Map<String, Object> expression(String name, String expr) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", name);
        e.put("expr", expr);
        return e;
    }

    private static Map<String, Object> model(String name, String column) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("node_relation", Map.of("alias", name));
        m.put("dialect", "oracle");
        m.put("columns", List.of(Map.of("name", column, "column", column, "type", "varchar")));
        return m;
    }

    @Test
    @DisplayName("다른 테이블을 쓰는 callee 와 caller 는 남고, 공유 컬럼명으로 끌려온 누출만 빠진다")
    void calleeAndCallerOnAnotherTableStay() {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(model("TB_PROD", "brch_cd"), model("TB_CUST", "cust_no")));
        manifest.put("expressions", List.of(
                expression("vip_customer", "TB_CUST.grade = 'VIP'"),
                expression("vip_branch", "TB_PROD.brch_cd = '01' AND EXPRESSION('vip_customer')"),
                expression("vip_count", "COUNT(CASE WHEN TB_CUST.cust_no IS NOT NULL AND EXPRESSION('vip_branch') THEN 1 END)"),
                expression("cust_branch", "TB_CUST.brch_cd IS NOT NULL")));
        Map<String, Object> schema = SemanticSchemaBuilder.build(manifest, List.of("TB_PROD"));
        assertThat(names(schema)).containsExactly("vip_customer", "vip_branch", "vip_count", "cust_branch");

        // SQL 분석은 TB_PROD 만 쓰는 vip_branch 하나를 남긴다 — 나머지는 본문이 TB_CUST 를 쓴다.
        when(expressionScopeResolver.inScopeExpressions(eq(100L), anyList(), eq(List.of("TB_PROD")), any()))
                .thenAnswer(inv -> {
                    List<Map<String, Object>> in = inv.getArgument(1);
                    List<Map<String, Object>> kept = new ArrayList<>();
                    for (Map<String, Object> e : in) {
                        if ("vip_branch".equals(e.get("name"))) kept.add(e);
                    }
                    return kept;
                });
        when(settingService.resolveExpressionTopK(100L)).thenReturn(SettingService.SEMANTIC_RETRIEVAL_DEFAULT_TOP_K);

        new ExpressionRetrievalApplier(expressionRetrieverLoader, expressionScopeResolver, settingService)
                .apply(schema, 100L, "user-a", "");

        assertThat(names(schema)).containsExactly("vip_customer", "vip_branch", "vip_count");
    }

    private static List<Object> names(Map<String, Object> schema) {
        List<Object> out = new ArrayList<>();
        for (Map<String, Object> e : listAt(schema, "expressions")) out.add(e.get("name"));
        return out;
    }
}
