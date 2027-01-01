package com.daquv.quvi.agent.nl2sql.prompt;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static com.daquv.quvi.fixture.JsonMaps.listAt;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 테이블을 고르면 그 테이블을 쓰는 expression 이 {@code EXPRESSION('name')} 으로 부르는 것과 그것을
 *          부르는 것도 함께 보인다(본문에 테이블이 없는 목록도 그 질의에 필요하다). 부를 수 있게 켠 expression 에만 부를
 *          자리(shape)와 쓸 글자(call)가 붙고, 본문이 테이블을 쓰면 부르는 SQL 이 FROM·JOIN 에 둘 테이블(tables)도
 *          agent 가 보는 model 이름으로 붙는다 — 안쪽 호출의 테이블까지.
 *
 * Rule: SL-C6, SL-I54
 */
@DisplayName("GetTableSchema — 부르는 expression 과 불리는 expression")
class SemanticSchemaBuilderExpressionCallTest {

    private static Map<String, Object> expression(String name, String expr, boolean referenceable) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("name", name);
        e.put("expr", expr);
        if (referenceable) e.put("referenceable", true);
        return e;
    }

    private static Map<String, Object> manifest(List<Map<String, Object>> expressions) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", "TB_PROD");
        model.put("node_relation", Map.of("alias", "T002M235"));
        model.put("dialect", "oracle");
        model.put("columns", List.of(Map.of("name", "brch_cd", "column", "brch_cd", "type", "varchar")));
        Map<String, Object> other = new LinkedHashMap<>();
        other.put("name", "TB_CUST");
        other.put("node_relation", Map.of("alias", "TB_CUST"));
        other.put("dialect", "oracle");
        other.put("columns", List.of(Map.of("name", "cust_no", "column", "cust_no", "type", "varchar")));
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(model, other));
        manifest.put("expressions", expressions);
        return manifest;
    }

    private static Map<String, Map<String, Object>> byName(Map<String, Object> built) {
        Map<String, Map<String, Object>> out = new LinkedHashMap<>();
        for (Map<String, Object> e : listAt(built, "expressions")) out.put((String) e.get("name"), e);
        return out;
    }

    @Test
    @DisplayName("테이블이 없는 목록도, 부르기만 하는 집계도 그 테이블의 expression 과 함께 온다")
    void callChainComesAlong() {
        Map<String, Object> manifest = manifest(List.of(
                expression("closed_branch", "'0010', '0142'", true),
                expression("active_product", "TB_PROD.brch_cd NOT IN (EXPRESSION('closed_branch'))", true),
                expression("active_count", "COUNT(CASE WHEN EXPRESSION('active_product') THEN 1 END)", false),
                expression("customer_count", "COUNT(DISTINCT TB_CUST.cust_no)", false)));

        Map<String, Map<String, Object>> shown = byName(SemanticSchemaBuilder.build(manifest, List.of("TB_PROD")));

        assertThat(shown.keySet()).containsExactly("closed_branch", "active_product", "active_count");
    }

    @Test
    @DisplayName("본문이 같아도 이름이 다른 expression 은 서로 다른 항목이라 각자 call 을 가진다")
    void sameBodyDifferentNamesAreSeparateItems() {
        Map<String, Object> manifest = manifest(List.of(
                expression("active_a", "TB_PROD.brch_cd = '0010'", true),
                expression("active_b", "TB_PROD.brch_cd = '0010'", true)));

        Map<String, Map<String, Object>> shown = byName(SemanticSchemaBuilder.build(manifest, List.of("TB_PROD")));

        assertThat(shown.keySet()).containsExactly("active_a", "active_b");
        assertThat(shown.get("active_b")).containsEntry("call", "EXPRESSION('active_b')");
    }

    @Test
    @DisplayName("켠 expression 에만 shape 와 call 이 붙는다 — 목록의 call 은 IN 자리를 보인다")
    void onlyReferenceableOnesCarryACall() {
        Map<String, Object> manifest = manifest(List.of(
                expression("closed_branch", "'0010', '0142'", true),
                expression("active_product", "TB_PROD.brch_cd NOT IN (EXPRESSION('closed_branch'))", true),
                expression("branch_count", "COUNT(DISTINCT TB_PROD.brch_cd)", false)));

        Map<String, Map<String, Object>> shown = byName(SemanticSchemaBuilder.build(manifest, List.of("TB_PROD")));

        assertThat(shown.get("closed_branch"))
                .containsEntry("shape", "list")
                .containsEntry("call", "column IN (EXPRESSION('closed_branch'))");
        assertThat(shown.get("active_product"))
                .containsEntry("shape", "condition")
                .containsEntry("call", "EXPRESSION('active_product')");
        assertThat(shown.get("branch_count")).doesNotContainKeys("shape", "call");
    }

    @Test
    @DisplayName("tables 는 부르는 SQL 이 이어 둘 테이블 전부다 — 물리 이름 본문도 model 이름으로, 안쪽 호출의 테이블까지")
    void tablesListEveryTableTheCallNeeds() {
        Map<String, Object> manifest = manifest(List.of(
                expression("closed_branch", "'0010', '0142'", true),
                expression("cust_branch", "TB_CUST.cust_no || T002M235.brch_cd", true),
                expression("active_product", "TB_PROD.brch_cd NOT IN (EXPRESSION('closed_branch'))", true),
                expression("active_cust", "EXPRESSION('active_product') AND tb_cust.cust_no IS NOT NULL", true)));

        Map<String, Map<String, Object>> shown = byName(SemanticSchemaBuilder.build(manifest, List.of("TB_PROD")));

        assertThat(shown.get("cust_branch")).containsEntry("tables", List.of("TB_CUST", "TB_PROD"));
        assertThat(shown.get("active_product")).containsEntry("tables", List.of("TB_PROD"));
        assertThat(shown.get("active_cust")).containsEntry("tables", List.of("TB_CUST", "TB_PROD"));
        assertThat(shown.get("closed_branch")).doesNotContainKey("tables");
    }
}
