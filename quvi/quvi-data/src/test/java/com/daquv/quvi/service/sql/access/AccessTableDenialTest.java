package com.daquv.quvi.service.sql.access;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.daquv.quvi.service.sql.access.AccessShaper.ShapeResult;

/**
 * Purpose: invariant — 테이블 거부({@code deny})의 계약.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>조건이 참인 요청자는 통과하고, 거짓인 요청자는 거부된다.</li>
 *   <li>조건을 채울 속성이 안 왔으면 통과가 아니라 <b>거부</b>다 — 못 걸면 그냥 열리는 규칙은
 *       권한이라는 말이 성립하지 않는다.</li>
 *   <li>거부 사유 어디에도 막힌 테이블 이름이 없다 — 이름을 실으면 그 문자열이 답변으로 새어
 *       "그런 테이블이 있다" 를 알린다.</li>
 *   <li>조건은 컬럼을 쓸 수 없다 — 답이 SQL 을 쓰기 전에 나와야 한다.</li>
 *   <li>조건 없는 거부는 저장되지 않는다 — 전원 차단은 모델을 Semantic Layer 에서 빼는 일이다.</li>
 *   <li>이 질의가 안 짚은 모델의 거부 규칙은 아무 일도 하지 않는다.</li>
 *   <li>이름만 같은 CTE 는 그 테이블이 아니다 — 실테이블을 읽는 참조가 하나라도 있으면 거부다.</li>
 * </ul>
 *
 * Rule: AS-A8, AS-I15, AS-I16
 */
class AccessTableDenialTest {

    private static Map<String, Object> denyManifest(String condition) {
        return Map.of("semantic_tables", List.of(Map.of(
                        "name", "salary",
                        "node_relation", Map.of("alias", "salary_info"),
                        "columns", List.of(Map.of("name", "amount", "column", "AMOUNT")),
                        "access_rules", List.of(Map.of(
                                "type", "deny",
                                "enforcement", "mandatory",
                                "expression", condition)))),
                "expressions", List.of());
    }

    private static ShapeResult shape(String sql, Map<String, Object> manifest,
                                     RequestAttributes attributes) {
        return AccessShaper.shape(sql, "postgres", manifest, attributes, true);
    }

    @Test
    void 조건이_참인_요청자는_통과한다() {
        ShapeResult result = shape("SELECT * FROM salary_info",
                denyManifest("{{deptCd}} IN ('1000', '2000')"),
                RequestAttributes.of(Map.of("deptCd", "1000")));

        assertThat(result.isRejected()).isFalse();
        // deny 는 source 를 다시 쓰지 않는다 — 통과하면 원문 그대로다.
        assertThat(result.isApplied()).isFalse();
    }

    @Test
    void 조건이_거짓인_요청자는_거부되고_사유에_테이블_이름이_없다() {
        ShapeResult result = shape("SELECT * FROM salary_info",
                denyManifest("{{deptCd}} IN ('1000', '2000')"),
                RequestAttributes.of(Map.of("deptCd", "9000")));

        assertThat(result.isRejected()).isTrue();
        assertThat(result.isTableDenied()).isTrue();
        assertThat(result.getReason()).doesNotContain("salary").doesNotContain("salary_info");
        assertThat(result.getDeniedColumns()).isEmpty();
    }

    @Test
    void 속성이_안_오면_거부된다() {
        ShapeResult result = shape("SELECT * FROM salary_info",
                denyManifest("{{deptCd}} IN ('1000')"), RequestAttributes.empty());

        assertThat(result.isTableDenied()).isTrue();
    }

    @Test
    void 빈_목록으로_실려_와도_거부된다() {
        ShapeResult result = shape("SELECT * FROM salary_info",
                denyManifest("{{deptCd}} IN ('1000')"),
                RequestAttributes.of(Map.of("deptCd", List.of())));

        assertThat(result.isTableDenied()).isTrue();
    }

    @Test
    void 목록값은_하나라도_겹치면_참이다() {
        ShapeResult result = shape("SELECT * FROM salary_info",
                denyManifest("{{depts}} IN ('1000', '2000')"),
                RequestAttributes.of(Map.of("depts", List.of("9000", "2000"))));

        assertThat(result.isRejected()).isFalse();
    }

    @Test
    void 한쪽만으로_답이_나면_나머지_속성이_없어도_판정한다() {
        // 3치 논리다. {{deptCd}} 가 맞았으면 {{rankCd}} 가 안 왔다는 이유로 막히지 않는다 —
        // 그 거부는 운영자가 쓴 조건 어디에도 안 적혀 있다.
        ShapeResult passed = shape("SELECT * FROM salary_info",
                denyManifest("{{deptCd}} IN ('1000') OR {{rankCd}} = '01'"),
                RequestAttributes.of(Map.of("deptCd", "1000")));
        assertThat(passed.isRejected()).isFalse();

        // 반대편도 같다 — AND 의 한쪽이 거짓이면 나머지를 안 봐도 거짓이다.
        ShapeResult denied = shape("SELECT * FROM salary_info",
                denyManifest("{{deptCd}} IN ('1000') AND {{rankCd}} = '01'"),
                RequestAttributes.of(Map.of("deptCd", "9999")));
        assertThat(denied.isTableDenied()).isTrue();
    }

    @Test
    void 이_질의가_안_짚은_모델의_거부_규칙은_아무_일도_하지_않는다() {
        ShapeResult result = shape("SELECT 1 FROM other_table",
                denyManifest("{{deptCd}} IN ('1000')"), RequestAttributes.empty());

        assertThat(result.isRejected()).isFalse();
    }

    @Test
    void 이름만_같은_CTE_를_읽는_질의는_통과한다() {
        for (String name : List.of("salary", "salary_info")) {
            assertThat(closed("WITH " + name + " AS (SELECT 1 AS a FROM sales) SELECT * FROM " + name)
                    .isRejected()).as(name).isFalse();
            assertThat(closed("WITH " + name + " AS (SELECT 1 AS a FROM sales) "
                    + "SELECT * FROM sales WHERE a IN (SELECT a FROM " + name + ")").isRejected()).as(name).isFalse();
        }
    }

    @Test
    void 같은_이름의_CTE_가_있어도_실테이블을_읽으면_거부된다() {
        for (String sql : List.of(
                // CTE 본문 안의 같은 이름은 자기 자신이 아니라 실테이블이다.
                "WITH salary_info AS (SELECT * FROM salary_info) SELECT * FROM salary_info",
                "WITH salary_info AS (SELECT 1 AS a) SELECT * FROM hr.salary_info",
                "WITH \"SALARY_INFO\" AS (SELECT 1 AS a) SELECT * FROM salary_info",
                // CTE 가 보이지 않는 블록의 참조다.
                "SELECT * FROM (WITH salary_info AS (SELECT 1 AS a) SELECT * FROM salary_info) x, salary_info",
                // 파생 테이블이 같은 별칭을 써도 실테이블 참조는 남는다.
                "SELECT 1 FROM salary_info t, (SELECT 1 AS a) t")) {
            assertThat(closed(sql).isTableDenied()).as(sql).isTrue();
        }
    }

    @Test
    void 이름을_풀_수_없는_문장은_모든_이름을_판정한다() {
        assertThat(closed("WITH broken AS (1 + 1), salary_info AS (SELECT 1 AS a) SELECT * FROM salary_info")
                .isTableDenied()).isTrue();
    }

    private static ShapeResult closed(String sql) {
        return shape(sql, denyManifest("{{deptCd}} IN ('1000')"), RequestAttributes.empty());
    }

    @Test
    void 미리보기_경로는_거부를_판정하지_않는다() {
        // probe SQL 은 보호될 테이블 자신을 읽는다 — 판정하면 같이 등록한 다른 규칙의 오타가
        // 영영 검증되지 않는다.
        ShapeResult result = AccessShaper.shape("SELECT * FROM salary_info",
                "postgres", denyManifest("{{deptCd}} IN ('1000')"));

        assertThat(result.isRejected()).isFalse();
    }

    @Test
    void 닫힌_모델은_어휘_표면에서_빠진다() {
        // 프롬프트의 {table_list}·{table_schema} 와 GetTableSchema 가 같은 manifest 를 본다 —
        // 한 표면만 좁히면 나머지에서 이름과 스키마가 샌다.
        Map<String, Object> manifest = denyManifest("{{deptCd}} IN ('1000')");

        assertThat(models(AccessDenial.withoutDenied(manifest, RequestAttributes.empty()))).isEmpty();
        assertThat(models(AccessDenial.withoutDenied(manifest,
                RequestAttributes.of(Map.of("deptCd", "1000"))))).hasSize(1);
    }

    @Test
    void 닫힌_모델이_없으면_manifest_를_복사하지_않는다() {
        // 로더가 인스턴스 캐시라 참조 동일성이 "같은 SL version" 을 뜻하는 자리가 있다.
        Map<String, Object> manifest = denyManifest("{{deptCd}} IN ('1000')");

        assertThat(AccessDenial.withoutDenied(manifest,
                RequestAttributes.of(Map.of("deptCd", "1000")))).isSameAs(manifest);
    }

    private static List<?> models(Map<String, Object> manifest) {
        return (List<?>) manifest.get("semantic_tables");
    }

    @Test
    void 컬럼을_쓴_조건은_저장되지_않는다() {
        assertThat(AccessDenial.rejectionOf("amount > 100 AND {{deptCd}} = '1000'"))
                .contains("컬럼");
    }

    @Test
    void 조건_없는_거부는_저장되지_않는다() {
        assertThat(AccessDenial.rejectionOf("")).isNotNull();
    }

    @Test
    void 속성을_안_보는_조건은_저장되지_않는다() {
        // 전원에게 똑같이 걸리는 거부는 모델을 Semantic Layer 에서 빼는 것과 같은 일이다.
        assertThat(AccessDenial.rejectionOf("'a' = 'b'")).contains("Request Attribute");
    }

    @Test
    void 판정할_수_없는_모양은_저장되지_않는다() {
        assertThat(AccessDenial.rejectionOf("{{deptCd}} LIKE '10%'")).isNotNull();
    }

    @Test
    void 쓸_수_있는_조건은_통과한다() {
        assertThat(AccessDenial.rejectionOf("{{deptCd}} IN ('1000', '2000')")).isNull();
        assertThat(AccessDenial.rejectionOf("{{role}} = 'admin' OR {{deptCd}} IN ('1000')")).isNull();
        assertThat(AccessDenial.rejectionOf("NOT ({{deptCd}} = '9000')")).isNull();
    }
}
