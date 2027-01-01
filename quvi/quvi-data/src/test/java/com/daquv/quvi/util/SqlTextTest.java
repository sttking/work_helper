package com.daquv.quvi.util;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: refactor-safety — 끝의 문장 종결자만 걷고 문자열 리터럴 안의 세미콜론은 남긴다는
 * 입출력 계약. 여기가 느슨해지면 SQL 이 조용히 잘린 채 실행된다.
 */
class SqlTextTest {

    @Test
    @DisplayName("끝 세미콜론과 주변 공백 제거")
    void stripsTrailingSemicolonAndWhitespace() {
        assertThat(SqlText.stripStatementTerminator("SELECT 1 FROM dual;")).isEqualTo("SELECT 1 FROM dual");
        assertThat(SqlText.stripStatementTerminator("SELECT 1 FROM dual ;  ")).isEqualTo("SELECT 1 FROM dual");
        assertThat(SqlText.stripStatementTerminator("  SELECT 1  ")).isEqualTo("SELECT 1");
    }

    @Test
    @DisplayName("연속 세미콜론도 모두 제거")
    void stripsMultipleTrailingSemicolons() {
        assertThat(SqlText.stripStatementTerminator("SELECT 1;;")).isEqualTo("SELECT 1");
        assertThat(SqlText.stripStatementTerminator("SELECT 1 ; ; ")).isEqualTo("SELECT 1");
    }

    @Test
    @DisplayName("문장 중간(리터럴 내부) 세미콜론은 보존 — 끝의 terminator만 제거")
    void keepsInnerSemicolon() {
        assertThat(SqlText.stripStatementTerminator("SELECT ';' FROM dual;"))
                .isEqualTo("SELECT ';' FROM dual");
    }

    @Test
    @DisplayName("세미콜론 없으면 trim만 수행")
    void noSemicolon_trimsOnly() {
        assertThat(SqlText.stripStatementTerminator("SELECT 1")).isEqualTo("SELECT 1");
    }

    @Test
    @DisplayName("null / blank / 세미콜론만 안전 처리")
    void nullAndBlankSafe() {
        assertThat(SqlText.stripStatementTerminator(null)).isNull();
        assertThat(SqlText.stripStatementTerminator("")).isEmpty();
        assertThat(SqlText.stripStatementTerminator("   ")).isEmpty();
        assertThat(SqlText.stripStatementTerminator(";")).isEmpty();
    }
}
