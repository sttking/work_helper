package com.daquv.quvi.service.sql.mask;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.service.sql.analyze.SqlAnalysisService.ComparisonSite;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 민감 컬럼과 비교되는 조건 리터럴(WHERE 고객명 = '홍길동')은 남는 기록의 문장에서 가려지고,
 * 평문 컬럼의 조건값과 실행하는 문장은 건드리지 않는다. 결과 값만 가리면 조건값이 trace·도구 이력에 그대로 남는다.
 *
 * Rule: DM-I9
 */
class ConditionLiteralMaskingTest {

    private static SensitiveMasker.Catalog catalog() {
        return SensitiveMasker.catalog(manifest(
                element("name", true, null),
                element("ssn", true, "LAST4"),
                element("dept", false, null)));
    }

    private static Map<String, Object> manifest(Map<String, Object>... elements) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("columns", List.of(elements));
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(model));
        return manifest;
    }

    private static Map<String, Object> element(String column, boolean sensitive, String maskFormat) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("column", column);
        e.put("mask_level", sensitive ? "HIDE_FROM_EVERYONE" : "NONE");
        e.put("mask_format", maskFormat);
        return e;
    }

    private static ComparisonSite site(int id, String column, String op, String... literals) {
        return new ComparisonSite(id, "emp", column, op, List.of(literals));
    }

    @Test
    void literalOfSensitiveColumnIsMaskedInRecordedText_andPlainColumnIsNot() {
        Map<String, String> values = SensitiveMasker.literalValues(catalog(),
                List.of(site(0, "NAME", "=", "홍길동"), site(1, "dept", "=", "영업팀")));

        String recorded = SensitiveMasker.redact(
                "SELECT * FROM emp WHERE name = '홍길동' AND dept = '영업팀'", values);

        assertThat(recorded).isEqualTo("SELECT * FROM emp WHERE name = '***' AND dept = '영업팀'");
    }

    @Test
    void maskingFormatOfTheColumnShapesTheMaskedLiteral() {
        Map<String, String> values = SensitiveMasker.literalValues(catalog(),
                List.of(site(0, "ssn", "IN", "9001011234567", "9505052345678")));

        assertThat(SensitiveMasker.redact("WHERE ssn IN ('9001011234567','9505052345678')", values))
                .doesNotContain("9001011234567").doesNotContain("9505052345678")
                .contains("4567").contains("5678");
    }

    @Test
    void likePatternMasksTheCoreWithoutItsWildcards() {
        Map<String, String> values = SensitiveMasker.literalValues(catalog(),
                List.of(site(0, "name", "LIKE", "%홍길동%")));

        assertThat(values).containsOnlyKeys("홍길동");
        assertThat(SensitiveMasker.redact("WHERE name LIKE '%홍길동%'", values))
                .isEqualTo("WHERE name LIKE '%***%'");
    }

    @Test
    void noSensitiveColumnMeansNothingToMask() {
        assertThat(SensitiveMasker.literalValues(catalog(), List.of(site(0, "dept", "=", "영업팀")))).isEmpty();
        assertThat(SensitiveMasker.literalValues(null, List.of(site(0, "name", "=", "홍길동")))).isEmpty();
    }

    @Test
    void literalCollectionStopsPastTheRedactionLimitLikeResultValues() {
        // 조건 리터럴도 결과 값과 같은 판정으로 걷는다 — 넘친 집합은 본문을 통째로 버리므로 상한 너머는 쌓지 않는다.
        int distinct = SensitiveMasker.MAX_REDACT_VALUES * 3;
        String[] literals = new String[distinct];
        for (int i = 0; i < distinct; i++) {
            literals[i] = "name-" + i;
        }

        Map<String, String> values = SensitiveMasker.literalValues(catalog(), List.of(site(0, "name", "IN", literals)));

        assertThat(values).hasSize(SensitiveMasker.MAX_REDACT_VALUES + 1);
        assertThat(SensitiveMasker.redact("name-1", values)).isEqualTo(SensitiveMasker.OVERFLOW_MARKER);
    }

    @Test
    void registryFoldsLiteralsIntoTheTurnsRedactionMaterial_andMarksTheTurnTouched() {
        MaskedValueRegistry registry = new MaskedValueRegistry();

        boolean collected = registry.collectLiterals("wf-1", catalog(), List.of(site(0, "name", "=", "홍길동")));

        assertThat(collected).isTrue();
        assertThat(registry.holdsSensitive("wf-1")).isTrue();
        assertThat(registry.redact("wf-1", "name = '홍길동'")).isEqualTo("name = '***'");
        assertThat(registry.redact("wf-other", "name = '홍길동'"))
                .as("다른 turn 의 문장은 이 turn 의 값으로 치환하지 않는다")
                .isEqualTo("name = '홍길동'");
        registry.clear("wf-1");
    }
}
