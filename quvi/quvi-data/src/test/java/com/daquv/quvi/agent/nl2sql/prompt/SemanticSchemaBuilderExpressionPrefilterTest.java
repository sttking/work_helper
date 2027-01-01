package com.daquv.quvi.agent.nl2sql.prompt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

import static com.daquv.quvi.fixture.JsonMaps.listAt;

/**
 * Purpose: refactor-safety — `SemanticSchemaBuilder.build` 의 expression prefilter recall 잠금.
 *          prefilter 는 권위 scope 가 아니라 느슨한 후보 추림이라, 그 모델의 정당한 expression 을
 *          누락(drop)하면 안 된다 — 정밀 cross-model drop 은 뒤단 ExpressionScopeResolver 책임.
 *          과거 element 논리명만 매칭하던 시절엔 (1) element 가 wrapper 논리명을 갖고 expr 이 물리
 *          컬럼명으로 작성되거나, (2) `SELECT COUNT(*) FROM t` 처럼 element 토큰이 본문에 없으면
 *          resolver 가 보기도 전에 누락됐다. 순수 static 함수라 외부 의존/mock 없음.
 *          (CLAUDE.md `Testing > Test purpose`)
 *
 * Rule: NR-C9, SL-I54, SLR-I10
 */
class SemanticSchemaBuilderExpressionPrefilterTest {

    /** element: name(논리명) + column(물리명). */
    private Map<String, Object> element(String name, String column) {
        Map<String, Object> el = new LinkedHashMap<>();
        el.put("name", name);
        el.put("type", "number");
        el.put("description", null);
        el.put("column", column);
        return el;
    }

    /** model: name(논리 identity) + node_relation.alias(물리 tableName) + elements. */
    private Map<String, Object> model(String name, String alias, List<Map<String, Object>> elements) {
        Map<String, Object> nodeRelation = new LinkedHashMap<>();
        nodeRelation.put("alias", alias);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("name", name);
        m.put("node_relation", nodeRelation);
        m.put("columns", elements);
        return m;
    }

    private Map<String, Object> expr(String body, String description) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("expr", body);
        e.put("description", description);
        return e;
    }

    private Map<String, Object> manifest(List<Map<String, Object>> models, List<Map<String, Object>> expressions) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", models);
        manifest.put("expressions", expressions);
        return manifest;
    }

    @SuppressWarnings("unchecked")
    private List<String> exprBodies(Map<String, Object> built) {
        List<Map<String, Object>> exprs = listAt(built, "expressions");
        List<String> bodies = new ArrayList<>();
        for (Map<String, Object> e : exprs) bodies.add((String) e.get("expr"));
        return bodies;
    }

    @Test
    @DisplayName("element 가 wrapper 논리명을 가져도, 물리 컬럼명으로 쓴 그 모델 expression 은 통과 (A)")
    void keepsExpressionWrittenWithPhysicalColumn() {
        Map<String, Object> manifest = manifest(
                List.of(model("잔액모델", "aicfo_cash",
                        List.of(element("잔액", "bal_amt"), element("통화", "curr_cd")))),
                List.of(
                        expr("SUM(bal_amt)", "물리 컬럼명으로 작성"),
                        expr("AVG(잔액)", "논리명으로 작성")));

        List<String> bodies = exprBodies(SemanticSchemaBuilder.build(manifest, List.of("잔액모델")));

        assertThat(bodies).containsExactlyInAnyOrder("SUM(bal_amt)", "AVG(잔액)");
    }

    @Test
    @DisplayName("element 토큰이 본문에 없어도 FROM 모델테이블만으로 통과 — tables-only expression (B)")
    void keepsTablesOnlyExpressionViaTableName() {
        Map<String, Object> manifest = manifest(
                List.of(model("잔액모델", "aicfo_cash",
                        List.of(element("잔액", "bal_amt")))),
                List.of(
                        expr("SELECT COUNT(*) FROM aicfo_cash", "건수"),
                        expr("SELECT * FROM aicfo_cash", "전체")));

        List<String> bodies = exprBodies(SemanticSchemaBuilder.build(manifest, List.of("잔액모델")));

        assertThat(bodies).containsExactlyInAnyOrder(
                "SELECT COUNT(*) FROM aicfo_cash", "SELECT * FROM aicfo_cash");
    }

    @Test
    @DisplayName("선택 모델과 어떤 토큰도 안 겹치는 expression 은 여전히 drop — prefilter 가 무력화되지 않음")
    void stillDropsUnrelatedExpression() {
        Map<String, Object> manifest = manifest(
                List.of(model("잔액모델", "aicfo_cash",
                        List.of(element("잔액", "bal_amt")))),
                List.of(
                        expr("SUM(bal_amt)", "관련"),
                        expr("MAX(unrelated_xyz)", "무관 — 토큰 없음")));

        List<String> bodies = exprBodies(SemanticSchemaBuilder.build(manifest, List.of("잔액모델")));

        assertThat(bodies).containsExactly("SUM(bal_amt)");
    }
}
