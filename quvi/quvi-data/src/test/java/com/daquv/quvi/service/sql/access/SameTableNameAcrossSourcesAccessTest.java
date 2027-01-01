package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.service.sql.access.AccessShaper.Fragments;
import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 이름이 같은 테이블이 DB Source 둘의 Model 로 있을 때, 행 권한과 테이블 거부는 문장이 실행될
 * 소스의 Model 것만 걸린다. 실행 소스를 모르면 schema 를 밝혀도 아무 쪽 규칙도 고르지 않고 거부하거나 막는다.
 *
 * <p>틀리면 B 소스의 테이블에 A 소스의 규칙이 걸리고 B 의 규칙은 빠진다 — 문법은 맞고 결과만 넓어진다.
 *
 * Rule: AS-I19
 */
class SameTableNameAcrossSourcesAccessTest {

    private static final long SOURCE_A = 7L;
    private static final long SOURCE_B = 8L;

    private static Map<String, Object> model(String name, long source, List<Map<String, Object>> rules) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", name);
        model.put("universe_source_id", source);
        model.put("node_relation", Map.of("alias", "customers"));
        model.put("columns", List.of(Map.of("name", "BRANCH", "column", "BRANCH")));
        model.put("access_rules", rules);
        return model;
    }

    private static Map<String, Object> model(String name, long source, String schema, List<Map<String, Object>> rules) {
        Map<String, Object> model = model(name, source, rules);
        model.put("node_relation", Map.of("alias", "customers", "schema_name", schema));
        return model;
    }

    private static Map<String, Object> manifest(Map<String, Object>... models) {
        return Map.of("semantic_tables", List.of(models), "expressions", List.of());
    }

    private static Map<String, Object> where(String expression) {
        return Map.of("type", "where", "enforcement", "mandatory", "expression", expression);
    }

    private static Fragments runningOn(Long source) {
        return new Fragments(null, false, source);
    }

    private static ShapeResult shape(String sql, Map<String, Object> manifest, Long source) {
        return AccessShaper.shape(sql, "postgres", manifest, RequestAttributes.empty(), false, runningOn(source));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> rulesOnlyOnB() {
        return manifest(model("고객_A", SOURCE_A, List.of()),
                model("고객_B", SOURCE_B, List.of(where("BRANCH = {{branch}}"))));
    }

    @Test
    void 실행_소스의_Model_규칙만_걸린다() {
        ShapeResult onB = shape("SELECT * FROM customers", rulesOnlyOnB(), SOURCE_B);

        assertThat(onB.isApplied()).isTrue();
        assertThat(onB.getShapedSql()).contains("BRANCH = {{branch}}");
    }

    @Test
    void 다른_소스에만_규칙이_있으면_실행_소스의_테이블에_남의_규칙을_걸지_않는다() {
        ShapeResult onA = shape("SELECT * FROM customers", rulesOnlyOnB(), SOURCE_A);

        assertThat(onA.isRejected()).isFalse();
        assertThat(onA.isApplied()).isFalse();
    }

    @SuppressWarnings("unchecked")
    @Test
    void 다른_소스_Model_의_논리_이름이_물리_이름과_같아도_실행_소스의_테이블에_걸리지_않는다() {
        Map<String, Object> deny = Map.of("type", "deny", "enforcement", "mandatory",
                "expression", "{{deptCd}} IN ('1000')");
        Map<String, Object> manifest = manifest(
                model("customers", SOURCE_B, List.of(where("BRANCH = {{branch}}"), deny)));
        RequestAttributes outsider = RequestAttributes.of(Map.of("deptCd", "9000"));

        ShapeResult onA = AccessShaper.shape("SELECT * FROM customers", "postgres", manifest, outsider, true,
                runningOn(SOURCE_A));

        assertThat(onA.isRejected()).isFalse();
        assertThat(onA.isApplied()).isFalse();
        assertThat(onA.isTableDenied()).isFalse();
    }

    @SuppressWarnings("unchecked")
    @Test
    void 두_소스에_서로_다른_규칙이_있으면_실행_소스의_것을_건다() {
        Map<String, Object> manifest = manifest(
                model("고객_A", SOURCE_A, List.of(where("BRANCH = {{branchA}}"))),
                model("고객_B", SOURCE_B, List.of(where("BRANCH = {{branchB}}"))));

        ShapeResult onB = shape("SELECT * FROM customers", manifest, SOURCE_B);

        assertThat(onB.getShapedSql()).contains("{{branchB}}").doesNotContain("{{branchA}}");
    }

    @SuppressWarnings("unchecked")
    @Test
    void 다른_소스_Model_의_결함_있는_규칙은_실행_소스의_문장을_거부하지_않는다() {
        Map<String, Object> unknownColumn = Map.of("type", "column", "enforcement", "mandatory",
                "expression", "NO_SUCH_COLUMN", "condition", "'quvi-operators' IN ({{groups}})");
        Map<String, Object> manifest = manifest(
                model("고객_A", SOURCE_A, List.of(where("BRANCH = {{branchA}}"))),
                model("고객_B", SOURCE_B, List.of(unknownColumn)));

        ShapeResult onA = shape("SELECT * FROM customers", manifest, SOURCE_A);
        ShapeResult onB = shape("SELECT * FROM customers", manifest, SOURCE_B);

        assertThat(onA.isRejected()).isFalse();
        assertThat(onA.getShapedSql()).contains("{{branchA}}");
        assertThat(onB.isRejected()).isTrue();
    }

    @Test
    void 실행_소스를_모르면_어느_쪽_규칙도_고르지_않고_거부된다() {
        ShapeResult unknown = shape("SELECT * FROM customers", rulesOnlyOnB(), null);

        assertThat(unknown.isRejected()).isTrue();
        assertThat(unknown.getReason()).contains("DB Source");
    }

    @SuppressWarnings("unchecked")
    @Test
    void 실행_소스를_모르면_schema_를_밝혀도_한_소스의_규칙을_고르지_않고_거부된다() {
        Map<String, Object> manifest = manifest(model("고객_A", SOURCE_A, "sales", List.of()),
                model("고객_B", SOURCE_B, "crm", List.of(where("BRANCH = {{branch}}"))));

        ShapeResult unknown = shape("SELECT * FROM sales.customers", manifest, null);

        assertThat(unknown.isRejected()).isTrue();
        assertThat(unknown.getReason()).contains("DB Source");
    }

    @SuppressWarnings("unchecked")
    @Test
    void 실행_소스를_모르면_schema_를_밝혀도_닫힌_후보가_있으면_막는다() {
        Map<String, Object> deny = Map.of("type", "deny", "enforcement", "mandatory",
                "expression", "{{deptCd}} IN ('1000')");
        Map<String, Object> manifest = manifest(model("고객_A", SOURCE_A, "sales", List.of(deny)),
                model("고객_B", SOURCE_B, "crm", List.of()));
        RequestAttributes outsider = RequestAttributes.of(Map.of("deptCd", "9000"));

        assertThat(AccessShaper.shape("SELECT * FROM crm.customers", "postgres", manifest, outsider, true,
                runningOn(null)).isTableDenied()).isTrue();
    }

    @SuppressWarnings("unchecked")
    @Test
    void 테이블_거부는_실행_소스의_Model_조건으로_판정한다() {
        Map<String, Object> deny = Map.of("type", "deny", "enforcement", "mandatory",
                "expression", "{{deptCd}} IN ('1000')");
        Map<String, Object> manifest = manifest(
                model("고객_A", SOURCE_A, List.of()),
                model("고객_B", SOURCE_B, List.of(deny)));
        RequestAttributes outsider = RequestAttributes.of(Map.of("deptCd", "9000"));

        assertThat(AccessShaper.shape("SELECT * FROM customers", "postgres", manifest, outsider, true,
                runningOn(SOURCE_A)).isTableDenied()).isFalse();
        assertThat(AccessShaper.shape("SELECT * FROM customers", "postgres", manifest, outsider, true,
                runningOn(SOURCE_B)).isTableDenied()).isTrue();
    }
}
