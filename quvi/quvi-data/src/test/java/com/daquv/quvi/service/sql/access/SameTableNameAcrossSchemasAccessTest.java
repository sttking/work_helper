package com.daquv.quvi.service.sql.access;

import com.daquv.quvi.service.sql.EncWrapper;
import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 한 소스의 서로 다른 schema 에 이름이 같은 테이블이 Model 둘로 있을 때, 행 권한·테이블 거부·
 * 암호화 키는 그 참조가 가리키는 schema 의 Model 것만 걸리고, 어느 schema 인지 정할 수 없으면 아무 쪽 규칙도
 * 고르지 않고 거부한다.
 *
 * <p>틀리면 B 테이블에 A 의 규칙이 걸리고 B 의 규칙은 빠진다 — 문법은 맞고 결과만 넓어진다.
 *
 * Rule: AS-I19
 */
class SameTableNameAcrossSchemasAccessTest {

    private static final long SOURCE = 7L;

    private static Map<String, Object> model(String name, String schema, List<Map<String, Object>> elements,
                                             List<Map<String, Object>> rules) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("name", name);
        model.put("universe_source_id", SOURCE);
        model.put("node_relation", Map.of("alias", "orders", "schema_name", schema));
        model.put("columns", elements);
        model.put("access_rules", rules);
        return model;
    }

    @SafeVarargs
    private static Map<String, Object> manifest(Map<String, Object>... models) {
        return Map.of("semantic_tables", List.of(models), "expressions", List.of());
    }

    private static Map<String, Object> el(String column, String encKey) {
        Map<String, Object> element = new LinkedHashMap<>();
        element.put("name", column);
        element.put("column", column);
        element.put("enc_key", encKey);
        return element;
    }

    private static Map<String, Object> where(String expression) {
        return Map.of("type", "where", "enforcement", "mandatory", "expression", expression);
    }

    /** s1.orders 는 규칙이 없고 s2.orders 에만 행 권한이 있다. */
    private static Map<String, Object> rulesOnlyOnS2() {
        return manifest(
                model("orders", "s1", List.of(el("BRANCH", null)), List.of()),
                model("hr_orders", "s2", List.of(el("BRANCH", null)), List.of(where("BRANCH = {{branch}}"))));
    }

    @Test
    void 규칙이_있는_schema_의_테이블에만_행_권한이_걸린다() {
        ShapeResult other = AccessShaper.shape("SELECT * FROM s1.orders", "postgres", rulesOnlyOnS2());
        ShapeResult own = AccessShaper.shape("SELECT * FROM s2.orders", "postgres", rulesOnlyOnS2());

        assertThat(other.isRejected()).isFalse();
        assertThat(other.isApplied()).isFalse();
        assertThat(own.isApplied()).isTrue();
        assertThat(own.getShapedSql()).contains("BRANCH = {{branch}}");
    }

    @Test
    void 규칙이_있는_Model_의_논리_이름이_물리_이름과_같아도_다른_schema_참조에_걸리지_않는다() {
        Map<String, Object> manifest = manifest(
                model("orders", "s1", List.of(el("BRANCH", null)), List.of(where("BRANCH = {{branch}}"))),
                model("hr_orders", "s2", List.of(el("BRANCH", null)), List.of()));

        ShapeResult other = AccessShaper.shape("SELECT * FROM s2.orders", "postgres", manifest);
        ShapeResult own = AccessShaper.shape("SELECT * FROM s1.orders", "postgres", manifest);

        assertThat(other.isRejected()).isFalse();
        assertThat(other.isApplied()).isFalse();
        assertThat(own.isApplied()).isTrue();
        assertThat(own.getShapedSql()).contains("BRANCH = {{branch}}");
    }

    @Test
    void 다른_schema_Model_의_결함_있는_규칙은_schema_를_밝힌_참조를_거부하지_않는다() {
        Map<String, Object> unknownColumn = Map.of("type", "column", "enforcement", "mandatory",
                "expression", "NO_SUCH_COLUMN", "condition", "'quvi-operators' IN ({{groups}})");
        Map<String, Object> manifest = manifest(
                model("orders", "s1", List.of(el("BRANCH", null)), List.of(where("BRANCH = {{branch}}"))),
                model("hr_orders", "s2", List.of(el("BRANCH", null)), List.of(unknownColumn)));

        ShapeResult other = AccessShaper.shape("SELECT * FROM s1.orders", "postgres", manifest);
        ShapeResult own = AccessShaper.shape("SELECT * FROM s2.orders", "postgres", manifest);

        assertThat(other.isRejected()).isFalse();
        assertThat(other.getShapedSql()).contains("BRANCH = {{branch}}");
        assertThat(own.isRejected()).isTrue();
    }

    @Test
    void schema_를_안_밝힌_참조는_어느_쪽_규칙도_고르지_않고_거부된다() {
        ShapeResult result = AccessShaper.shape("SELECT * FROM orders", "postgres", rulesOnlyOnS2());

        assertThat(result.isRejected()).isTrue();
        assertThat(result.getReason()).contains("schema");
    }

    @Test
    void 테이블_거부는_가리킨_schema_의_Model_조건으로_판정한다() {
        Map<String, Object> deny = Map.of("type", "deny", "enforcement", "mandatory",
                "expression", "{{deptCd}} IN ('1000')");
        Map<String, Object> manifest = manifest(
                model("orders", "s1", List.of(el("BRANCH", null)), List.of()),
                model("hr_orders", "s2", List.of(el("BRANCH", null)), List.of(deny)));
        RequestAttributes outsider = RequestAttributes.of(Map.of("deptCd", "9000"));

        assertThat(AccessShaper.shape("SELECT * FROM s1.orders", "postgres", manifest, outsider, true)
                .isTableDenied()).isFalse();
        assertThat(AccessShaper.shape("SELECT * FROM s2.orders", "postgres", manifest, outsider, true)
                .isTableDenied()).isTrue();
        assertThat(AccessShaper.shape("SELECT * FROM orders", "postgres", manifest, outsider, true)
                .isTableDenied()).isTrue();
    }

    @Test
    void 같은_이름_테이블의_암호화_키가_갈리면_감싸지_않고_거부한다() {
        Map<String, Object> manifest = manifest(
                model("orders", "s1", List.of(el("ACCT_NO", "KEY_A")), List.of()),
                model("hr_orders", "s2", List.of(el("ACCT_NO", null)), List.of()));

        EncWrapper.Result result = EncWrapper.wrap(
                "SELECT * FROM s1.orders WHERE ACCT_NO = '110'", "postgres", manifest);

        assertThat(result.rejection()).contains("ACCT_NO");
    }

    @Test
    void 같은_이름_테이블의_암호화_키가_같으면_그대로_감싼다() {
        Map<String, Object> manifest = manifest(
                model("orders", "s1", List.of(el("ACCT_NO", "KEY_A")), List.of()),
                model("hr_orders", "s2", List.of(el("ACCT_NO", "KEY_A")), List.of()));

        EncWrapper.Result result = EncWrapper.wrap(
                "SELECT * FROM s2.orders WHERE ACCT_NO = '110'", "postgres", manifest);

        assertThat(result.rejection()).isNull();
        assertThat(result.sql()).contains("{{enc.KEY_A:110}}");
    }
}
