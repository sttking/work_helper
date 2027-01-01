package com.daquv.quvi.service.answertemplate;

import java.time.LocalDate;
import java.time.LocalDateTime;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.daquv.quvi.dto.query.ColumnType;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 형식 지정자가 없을 때 값이 어떤 글자가 되는가. 사용자가 보는 문자열
 * 자체라 바뀌면 문의가 들어오는 자리다.
 *
 * <p>날짜 표기가 특히 그렇다 — 옛 경로는 값을 JSON 으로 직렬화해 파이썬에 넘겼으므로 사용자가
 * 보던 것은 {@code JsonMappers.DATE_AS_STRING} 의 ISO 표기였다. 이제 JVM 값을 그대로 보게 되면서
 * {@code toString()} 으로 흘리면 표기가 조용히 갈린다.
 */
class ValueTextTest {

    private static String of(ColumnType type, Object value) {
        return ResultFixture.render("{v.iloc[0]}", ResultFixture.one("v", type, value));
    }

    @Test
    @DisplayName("날짜·시각은 ISO 표기로 — 옛 경로가 보여 주던 문자열을 유지한다")
    void temporalIsIso() {
        assertThat(of(ColumnType.DATE, LocalDate.of(2026, 8, 25))).isEqualTo("2026-08-25");
        assertThat(of(ColumnType.TIMESTAMP, LocalDateTime.of(2026, 8, 25, 13, 5)))
                .isEqualTo("2026-08-25T13:05:00");
    }

    @Test
    @DisplayName("십진값은 소스가 실은 자릿수를 지킨다 — 300.00 을 300.0 으로 줄이지 않는다")
    void decimalKeepsScale() {
        assertThat(ResultFixture.value("amt.sum()", ResultFixture.decimals("amt", "100.00", "200.00")))
                .isEqualTo("300.00");
    }

    @Test
    @DisplayName("불리언·빈 셀은 파이썬 표기 — 프롬프트가 그 어휘로 쓰여 있다")
    void pythonLiterals() {
        assertThat(of(ColumnType.BOOLEAN, Boolean.TRUE)).isEqualTo("True");
        assertThat(of(ColumnType.BOOLEAN, Boolean.FALSE)).isEqualTo("False");
        assertThat(of(ColumnType.INTEGER, null)).isEqualTo("None");
    }

    @Test
    @DisplayName("부동소수는 지수 표기 경계까지 옛 경로를 따른다")
    void floatNotation() {
        assertThat(of(ColumnType.DOUBLE, 1.0d)).isEqualTo("1.0");
        assertThat(of(ColumnType.DOUBLE, 1e16d)).isEqualTo("1e+16");
        assertThat(of(ColumnType.DOUBLE, 1e15d)).isEqualTo("1000000000000000.0");
    }

    @Test
    @DisplayName("!r 은 문자열에 따옴표를 두르고 수에는 두르지 않는다")
    void repr() {
        assertThat(ResultFixture.render("{v.iloc[0]!r}", ResultFixture.strings("v", "서울")))
                .isEqualTo("'서울'");
        assertThat(ResultFixture.render("{v.iloc[0]!r}", ResultFixture.ints("v", 5))).isEqualTo("5");
    }
}
