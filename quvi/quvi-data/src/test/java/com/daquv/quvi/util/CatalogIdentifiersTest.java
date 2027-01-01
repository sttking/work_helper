package com.daquv.quvi.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — catalog 한정자 식별자 규칙. 이 값은 방출 SQL의 3-part 앞자리
 * (BigQuery project / Snowflake·Databricks catalog)로 그대로 나가므로, 공백·인용부호 등 깨진
 * 3-part나 injection을 만드는 값은 거부하고("Custom API" 같은 표시 label 함정 차단), 정상 catalog
 * (BigQuery hyphen project 포함)는 허용해야 한다. 순수 input→output (Spring·mock 없음).
 */
class CatalogIdentifiersTest {

    @Test
    @DisplayName("정상 catalog 식별자는 허용 (BigQuery hyphen project, dot, underscore 포함)")
    void acceptsValidIdentifiers() {
        assertThat(CatalogIdentifiers.isValid("SalesDB")).isTrue();
        assertThat(CatalogIdentifiers.isValid("my-gcp-project")).isTrue();
        assertThat(CatalogIdentifiers.isValid("db2")).isTrue();
        assertThat(CatalogIdentifiers.isValid("analytics_prod")).isTrue();
    }

    @Test
    @DisplayName("null/blank/공백·특수문자 포함 값은 거부 (label 함정·injection 차단)")
    void rejectsInvalidValues() {
        assertThat(CatalogIdentifiers.isValid(null)).isFalse();
        assertThat(CatalogIdentifiers.isValid("")).isFalse();
        assertThat(CatalogIdentifiers.isValid("   ")).isFalse();
        assertThat(CatalogIdentifiers.isValid("Custom API")).isFalse();   // 공백 label
        assertThat(CatalogIdentifiers.isValid("proj;DROP")).isFalse();     // injection 시도
        assertThat(CatalogIdentifiers.isValid("`proj`")).isFalse();        // 백틱
    }
}
