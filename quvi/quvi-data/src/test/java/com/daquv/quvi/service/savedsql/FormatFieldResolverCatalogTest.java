package com.daquv.quvi.service.savedsql;

import com.daquv.quvi.dto.savedsql.FormatFieldDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 선언하는 쪽에 보여주는 카탈로그와 서버 치환 테이블은 같은 정의에서 나온다:
 *          카탈로그의 모든 항목은 {@code {{name}}} 이 그 항목의 예시값으로 치환되고, 카탈로그에 없는
 *          이름은 치환되지 않는다. 월 단위 항목은 6자리(`YYYYMM`)·`_dash` 는 `YYYY-MM`, 연 단위는
 *          4자리이며 `_dash` 변형을 카탈로그에 내놓지 않는다.
 *          (2026-07 고객 사례: 월 문자열 컬럼 `ym <= '2026-07'` 을 옮길 어휘가 카탈로그에 없어
 *          보고서가 생성 월에 고정됐다.)
 *
 * Rule: CR-C39
 */
class FormatFieldResolverCatalogTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    // 고정 시각: 실행이 KST 자정을 넘어도 카탈로그와 치환이 같은 날을 본다. 1월 1일은 전월·작년이 해를 넘는 자리다.
    private final FormatFieldResolver resolver = new FormatFieldResolver(new ObjectMapper(),
            Clock.fixed(ZonedDateTime.of(2026, 1, 1, 0, 0, 0, 0, SEOUL).toInstant(), SEOUL));

    @Test
    void everyCatalogEntryResolvesToItsExampleValue() {
        for (FormatFieldDefinition def : resolver.getFieldCatalog()) {
            assertThat(resolver.resolve("{{" + def.getName() + "}}"))
                    .as(def.getName())
                    .isEqualTo(def.getExampleValue());
        }
    }

    @Test
    void monthAndYearEntriesHaveTheirOwnDigitShape() {
        Set<String> names = resolver.getFieldCatalog().stream()
                .map(FormatFieldDefinition::getName).collect(Collectors.toSet());
        assertThat(names).contains("this_month", "this_month_dash", "last_month", "last_month_dash",
                "three_months_ago", "six_months_ago", "twelve_months_ago", "same_month_last_year",
                "this_year", "last_year");
        assertThat(names).doesNotContain("this_year_dash", "last_year_dash");

        assertThat(resolver.resolve("{{this_month}}")).isEqualTo("202601");
        assertThat(resolver.resolve("{{this_month_dash}}")).isEqualTo("2026-01");
        assertThat(resolver.resolve("{{last_month}}")).isEqualTo("202512");
        assertThat(resolver.resolve("{{same_month_last_year_dash}}")).isEqualTo("2025-01");
        assertThat(resolver.resolve("{{this_year}}")).isEqualTo("2026");
        assertThat(resolver.resolve("{{last_year}}")).isEqualTo("2025");
    }

    @Test
    void monthStringColumnComparisonKeepsItsMeaning() {
        // 월 문자열 컬럼에 월 단위 값을 넣어야 문자열 비교가 그 달을 포함한다.
        String sql = resolver.resolve("WHERE ym >= '{{twelve_months_ago_dash}}' AND ym <= '{{this_month_dash}}'");
        List<String> literals = List.of(sql.split("'")).stream()
                .filter(t -> t.matches("\\d{4}-\\d{2}")).toList();
        assertThat(literals).hasSize(2);
        assertThat(literals.get(0)).isLessThan(literals.get(1));
    }

    @Test
    void unknownNameIsLeftUntouched() {
        assertThat(resolver.resolve("{{months_ago_4}}")).isEqualTo("{{months_ago_4}}");
    }
}
