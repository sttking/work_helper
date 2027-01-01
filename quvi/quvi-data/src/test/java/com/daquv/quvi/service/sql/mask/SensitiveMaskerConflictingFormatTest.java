package com.daquv.quvi.service.sql.mask;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 사전은 컬럼 이름으로만 짝을 짓기 때문에, 서로 다른 테이블의 같은 이름 컬럼이 서로 다른
 * Masking Format 을 가지면 어느 쪽 형식으로도 가릴 수 없다. 형식은 정규식·자리를 직접 적는 자유 규칙이라
 * 어느 쪽이 더 센지 정할 수 없으므로, 갈리면 전부 가린다(fail-closed). 그러지 않으면 목록에서 나중에 나온
 * 테이블의 부분 형식이 앞선 테이블의 컬럼에도 적용되어, 전부 가리도록 정한 값의 첫·끝 글자가 보인다.
 * 형식이 같은 겹침은 그 형식 그대로 가린다.
 *
 * Rule: DM-A4
 */
class SensitiveMaskerConflictingFormatTest {

    private static Map<String, Object> element(String column, String maskFormat) {
        Map<String, Object> e = new LinkedHashMap<>();
        e.put("column", column);
        e.put("mask_level", "HIDE_FROM_EVERYONE");
        e.put("mask_format", maskFormat);
        return e;
    }

    private static Map<String, Object> table(String key, Map<String, Object>... columns) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put(key, List.of(columns));
        return model;
    }

    private static Map<String, Object> manifest(Map<String, Object>... tables) {
        Map<String, Object> manifest = new LinkedHashMap<>();
        manifest.put("semantic_tables", List.of(tables));
        return manifest;
    }

    private static String maskedNameOf(SensitiveMasker.Catalog catalog) {
        SqlResult result = new SqlResult(
                List.of(new ColumnHeader("cust_nm", ColumnType.VARCHAR)),
                new ArrayList<>(List.<Object[]>of(new Object[]{"홍길동"})));
        SensitiveMasker.Masked masked = SensitiveMasker.mask(catalog,
                "SELECT cust_nm FROM customers", Map.of("cust_nm", "cust_nm"), result);
        return (String) masked.result().rows().get(0)[0];
    }

    @SuppressWarnings("unchecked")
    @Test
    void sameNameWithDifferentFormatsInTwoTablesIsMaskedWholeInEitherOrder() {
        Map<String, Object> customers = table("columns", element("cust_nm", "FULL"));
        Map<String, Object> orders = table("columns", element("cust_nm", "HEAD_TAIL"));

        assertThat(maskedNameOf(SensitiveMasker.catalog(manifest(customers, orders)))).isEqualTo("***");
        assertThat(maskedNameOf(SensitiveMasker.catalog(manifest(orders, customers)))).isEqualTo("***");
    }

    @SuppressWarnings("unchecked")
    @Test
    void aFormatThatReturnsAfterADisagreementDoesNotWinBack() {
        Map<String, Object> a = table("columns", element("cust_nm", "HEAD_TAIL"));
        Map<String, Object> b = table("columns", element("cust_nm", "LAST4"));
        Map<String, Object> c = table("columns", element("cust_nm", "HEAD_TAIL"));

        assertThat(maskedNameOf(SensitiveMasker.catalog(manifest(a, b, c)))).isEqualTo("***");
    }

    @SuppressWarnings("unchecked")
    @Test
    void sameNameWithTheSameFormatKeepsThatFormat() {
        Map<String, Object> customers = table("columns", element("cust_nm", "HEAD_TAIL"));
        Map<String, Object> orders = table("columns", element("cust_nm", "HEAD_TAIL"));

        assertThat(maskedNameOf(SensitiveMasker.catalog(manifest(customers, orders)))).isEqualTo("홍*동");
    }

    @SuppressWarnings("unchecked")
    @Test
    void aTakenDownColumnWithADifferentFormatCountsAsADisagreement() {
        Map<String, Object> orders = table("inactive_columns", element("cust_nm", "HEAD_TAIL"));
        Map<String, Object> customers = table("columns", element("cust_nm", "FULL"));

        assertThat(maskedNameOf(SensitiveMasker.catalog(manifest(customers, orders)))).isEqualTo("***");
        assertThat(maskedNameOf(SensitiveMasker.catalog(manifest(orders, customers)))).isEqualTo("***");
    }
}
