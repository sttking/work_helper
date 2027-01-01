package com.daquv.quvi.migration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: incident — description 을 expr 맨 앞 주석으로 합치는 이행이 설명 속 주석 끝 표지({@code *}{@code /})로
 *          주석을 일찍 닫으면 설명 뒤쪽이 SQL 로 읽혀 expression 이 깨진다. 이행은 설명을 잃지도 SQL 을 바꾸지도 않는다.
 */
class SlExprNameAndSqlStoreMigrationTest {

    @Test
    @DisplayName("설명이 있으면 맨 앞 주석이 되고 원래 SQL 은 그대로 뒤에 온다")
    void descriptionBecomesLeadingComment() {
        assertThat(SlExprNameAndSqlStoreMigration.compose("합계 금액", "SUM(amount)"))
                .isEqualTo("/* 합계 금액 */\nSUM(amount)");
    }

    @Test
    @DisplayName("설명이 없거나 공백뿐이면 SQL 만 남는다")
    void blankDescriptionLeavesSql() {
        assertThat(SlExprNameAndSqlStoreMigration.compose(null, "SUM(amount)")).isEqualTo("SUM(amount)");
        assertThat(SlExprNameAndSqlStoreMigration.compose("  ", "SUM(amount)")).isEqualTo("SUM(amount)");
        assertThat(SlExprNameAndSqlStoreMigration.compose("설명", null)).isEqualTo("/* 설명 */\n");
    }

    @Test
    @DisplayName("설명 속 주석 끝 표지는 글자 사이를 띄워 주석이 일찍 닫히지 않는다")
    void commentTerminatorInsideDescriptionIsDefused() {
        String composed = SlExprNameAndSqlStoreMigration.compose("a */ DROP TABLE x; /* b", "SUM(x)");

        assertThat(composed).isEqualTo("/* a * / DROP TABLE x; /* b */\nSUM(x)");
        assertThat(composed.indexOf("*/")).as("끝 표지는 맨 끝 하나뿐").isEqualTo(composed.lastIndexOf("*/"));
    }
}
