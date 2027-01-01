package com.daquv.quvi.service.savedsql;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 카탈로그가 내는 이름과 값은 날짜 계산을 gold SQL 템플릿 엔진과
 *          한 벌로 합치기 전과 똑같다. 기대값은 합치기 전 구현을 손으로 옮겨 적은 것이라, 표현식
 *          선언이 잘못 바뀌면(예: {@code today - 1m} 이 {@code today - 2m} 로) 여기서 걸린다.
 *
 * <p>기준일은 계산이 어긋나기 쉬운 자리로 골랐다: 월말(1/31 — 한 달 빼면 clamp), 윤년 2/29,
 * 연말 12/31, 월초이자 일요일(3/1 — 주 시작이 전달로 넘어간다), 그리고 평범한 금요일.
 *
 * Rule: CR-C39
 */
class FormatFieldCatalogEquivalenceTest {

    private final FormatFieldResolver resolver = new FormatFieldResolver(new ObjectMapper());

    @Test
    void monthEndAnchor_clampsWhenSubtractingAMonth() {
        assertCatalog(LocalDate.of(2026, 1, 31), """
                today|20260131|2026-01-31
                yesterday|20260130|2026-01-30
                seven_days_ago|20260124|2026-01-24
                thirty_days_ago|20260101|2026-01-01
                this_week_start|20260126|2026-01-26
                this_month_start|20260101|2026-01-01
                last_month_start|20251201|2025-12-01
                last_month_end|20251231|2025-12-31
                this_quarter_start|20260101|2026-01-01
                this_year_start|20260101|2026-01-01
                this_month|202601|2026-01
                last_month|202512|2025-12
                three_months_ago|202510|2025-10
                six_months_ago|202507|2025-07
                twelve_months_ago|202501|2025-01
                same_month_last_year|202501|2025-01
                this_year|2026|2026
                last_year|2025|2025
                """);
    }

    @Test
    void leapDayAnchor() {
        assertCatalog(LocalDate.of(2024, 2, 29), """
                today|20240229|2024-02-29
                yesterday|20240228|2024-02-28
                seven_days_ago|20240222|2024-02-22
                thirty_days_ago|20240130|2024-01-30
                this_week_start|20240226|2024-02-26
                this_month_start|20240201|2024-02-01
                last_month_start|20240101|2024-01-01
                last_month_end|20240131|2024-01-31
                this_quarter_start|20240101|2024-01-01
                this_year_start|20240101|2024-01-01
                this_month|202402|2024-02
                last_month|202401|2024-01
                three_months_ago|202311|2023-11
                six_months_ago|202308|2023-08
                twelve_months_ago|202302|2023-02
                same_month_last_year|202302|2023-02
                this_year|2024|2024
                last_year|2023|2023
                """);
    }

    @Test
    void yearEndAnchor() {
        assertCatalog(LocalDate.of(2026, 12, 31), """
                today|20261231|2026-12-31
                yesterday|20261230|2026-12-30
                seven_days_ago|20261224|2026-12-24
                thirty_days_ago|20261201|2026-12-01
                this_week_start|20261228|2026-12-28
                this_month_start|20261201|2026-12-01
                last_month_start|20261101|2026-11-01
                last_month_end|20261130|2026-11-30
                this_quarter_start|20261001|2026-10-01
                this_year_start|20260101|2026-01-01
                this_month|202612|2026-12
                last_month|202611|2026-11
                three_months_ago|202609|2026-09
                six_months_ago|202606|2026-06
                twelve_months_ago|202512|2025-12
                same_month_last_year|202512|2025-12
                this_year|2026|2026
                last_year|2025|2025
                """);
    }

    @Test
    void sundayMonthStartAnchor_weekStartFallsIntoThePreviousMonth() {
        assertCatalog(LocalDate.of(2026, 3, 1), """
                today|20260301|2026-03-01
                yesterday|20260228|2026-02-28
                seven_days_ago|20260222|2026-02-22
                thirty_days_ago|20260130|2026-01-30
                this_week_start|20260223|2026-02-23
                this_month_start|20260301|2026-03-01
                last_month_start|20260201|2026-02-01
                last_month_end|20260228|2026-02-28
                this_quarter_start|20260101|2026-01-01
                this_year_start|20260101|2026-01-01
                this_month|202603|2026-03
                last_month|202602|2026-02
                three_months_ago|202512|2025-12
                six_months_ago|202509|2025-09
                twelve_months_ago|202503|2025-03
                same_month_last_year|202503|2025-03
                this_year|2026|2026
                last_year|2025|2025
                """);
    }

    @Test
    void ordinaryMidMonthAnchor() {
        assertCatalog(LocalDate.of(2026, 9, 11), """
                today|20260911|2026-09-11
                yesterday|20260910|2026-09-10
                seven_days_ago|20260904|2026-09-04
                thirty_days_ago|20260812|2026-08-12
                this_week_start|20260907|2026-09-07
                this_month_start|20260901|2026-09-01
                last_month_start|20260801|2026-08-01
                last_month_end|20260831|2026-08-31
                this_quarter_start|20260701|2026-07-01
                this_year_start|20260101|2026-01-01
                this_month|202609|2026-09
                last_month|202608|2026-08
                three_months_ago|202606|2026-06
                six_months_ago|202603|2026-03
                twelve_months_ago|202509|2025-09
                same_month_last_year|202509|2025-09
                this_year|2026|2026
                last_year|2025|2025
                """);
    }

    /** 이름 집합까지 통째로 비교한다 — 항목이 조용히 늘거나 사라지는 것도 회귀다. */
    private void assertCatalog(LocalDate anchor, String expectedTable) {
        Map<String, String> expected = new LinkedHashMap<>();
        for (String line : expectedTable.strip().split("\\R")) {
            String[] cells = line.split("\\|");
            expected.put(cells[0], cells[1] + " / " + cells[2]);
        }

        Map<String, String> actual = new LinkedHashMap<>();
        for (FormatFieldResolver.CatalogEntry e : resolver.catalogEntries(anchor)) {
            actual.put(e.name(), e.compact() + " / " + e.dash());
        }

        assertThat(actual).as("catalog at %s", anchor).containsExactlyInAnyOrderEntriesOf(expected);
    }
}
