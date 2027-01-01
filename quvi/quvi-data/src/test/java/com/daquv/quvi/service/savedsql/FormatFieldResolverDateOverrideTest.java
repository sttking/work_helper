package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.exception.BusinessException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Purpose: invariant — 달력에 없는 날짜(2024-02-30 등)는 override 로 받지 않고, 거절한 파라미터를 이름으로 댄다.
 * 가까운 날로 당겨 받으면 사용자 의도와 다른 결과가 조용히 나간다.
 */
class FormatFieldResolverDateOverrideTest {

    private final FormatFieldResolver resolver = new FormatFieldResolver(new ObjectMapper());

    private static final String DATE_SQL = "SELECT * FROM t WHERE d = '{{day}}'";
    private static final String DATE_FIELDS = "[{\"fieldName\":\"day\",\"type\":\"DATE\",\"originalValue\":\"2024-01-01\"}]";
    private static final String RANGE_SQL = "SELECT * FROM t WHERE d BETWEEN '{{period_start}}' AND '{{period_end}}'";
    private static final String RANGE_FIELDS =
            "[{\"fieldName\":\"period\",\"type\":\"DATE_RANGE\",\"originalValue\":\"[\\\"2024-01-01\\\",\\\"2024-01-31\\\"]\"}]";

    @Test
    void dateOverrideThatIsNotACalendarDayIsRejectedWithItsName() {
        assertThatThrownBy(() -> resolver.resolve(DATE_SQL, DATE_FIELDS, Map.of("day", "2024-02-30")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("day");
        assertThatThrownBy(() -> resolver.resolve(DATE_SQL, DATE_FIELDS, Map.of("day", "2024-04-31")))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void dateRangeBoundThatIsNotACalendarDayIsRejectedWithItsName() {
        assertThatThrownBy(() -> resolver.resolve(RANGE_SQL, RANGE_FIELDS,
                Map.of("period_start", "2024-02-01", "period_end", "2023-02-29")))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("period_end");
    }

    @Test
    void realCalendarDaysIncludingLeapDayStillPass() {
        assertThat(resolver.resolve(DATE_SQL, DATE_FIELDS, Map.of("day", "2024-02-29"))).contains("2024-02-29");
        assertThat(resolver.resolve(RANGE_SQL, RANGE_FIELDS,
                Map.of("period_start", "2024-02-01", "period_end", "2024-02-29"))).contains("2024-02-29");
    }
}
