package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 깨진 사용자 칸 하나가 다른 칸을 조용히 버리게 하지 않는다. 버리면 모든 {{…}} 가 풀리지 않은 채 DB 로 가서
 * 0행이 나오고 어느 칸이 깨졌는지 남지 않는다. 깨진 칸을 이름으로 대고 SQL 만들기를 멈추며, 멀쩡한 칸만 있으면 그대로 푼다.
 */
class FormatFieldResolverMalformedEntryTest {

    private final FormatFieldResolver resolver = new FormatFieldResolver(new ObjectMapper());

    private static final String SQL = "SELECT * FROM t WHERE region = '{{region}}' AND d BETWEEN '{{period_start}}' AND '{{period_end}}'";

    @Test
    void aBrokenDateRangeNamesItsFieldInsteadOfLeavingEveryPlaceholderUnresolved() {
        String fields = "[{\"fieldName\":\"region\",\"type\":\"STRING_ENUM\",\"originalValue\":\"서울\",\"values\":[\"서울\",\"부산\"]},"
                + "{\"fieldName\":\"period\",\"type\":\"DATE_RANGE\",\"originalValue\":\"\"}]";

        assertThatThrownBy(() -> resolver.resolve(SQL, fields, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("period");
    }

    @Test
    void wellFormedUserFieldsStillResolve() {
        String fields = "[{\"fieldName\":\"region\",\"type\":\"STRING_ENUM\",\"originalValue\":\"서울\",\"values\":[\"서울\",\"부산\"]},"
                + "{\"fieldName\":\"period\",\"type\":\"DATE_RANGE\",\"originalValue\":\"[\\\"2026-01-01\\\",\\\"2026-01-31\\\"]\"}]";

        assertThat(resolver.resolve(SQL, fields, null)).doesNotContain("{{");
    }
}
