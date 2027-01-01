package com.daquv.quvi.service.notification;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 받는 곳에 거는 SQL 조건은 SELECT(또는 WITH … SELECT) 문장 하나이고, 문장 하나는 그대로 받는다.
 *
 * <p>잠그는 주장:
 * <ul>
 *   <li>문자열·인용 식별자·주석 안의 {@code ;}, 끝의 {@code ;} 뒤에 붙은 주석은 둘째 문장으로 세지 않는다.</li>
 *   <li>{@code ;} 로 이어 붙인 둘째 문장, SELECT·WITH 로 시작하지 않는 문장은 거절한다.</li>
 * </ul>
 */
class NotificationConditionSqlTest {

    private static String problem(String sql) {
        return NotificationConditionRunner.selectOnlyProblem(sql);
    }

    @Test
    void aSemicolonThatEndsNoStatementDoesNotMakeASecondOne() {
        assertThat(problem("SELECT 1 FROM t WHERE memo = 'a;b'")).isNull();
        assertThat(problem("SELECT \"a;b\" FROM t")).isNull();
        assertThat(problem("SELECT 1 FROM t; -- checked")).isNull();
        assertThat(problem("SELECT 1 FROM t /* a;b */ WHERE x = 1;;")).isNull();
        assertThat(problem("-- 조건\nWITH x AS (SELECT 1) SELECT * FROM x;\n")).isNull();
    }

    @Test
    void aSecondStatementOrANonSelectIsRefused() {
        assertThat(problem("SELECT 1 FROM t; DELETE FROM t")).isEqualTo("a condition is a single statement");
        assertThat(problem("SELECT 'a;b'; SELECT 2")).isEqualTo("a condition is a single statement");
        assertThat(problem("/* x */ DELETE FROM t WHERE memo = 'SELECT'")).isEqualTo("a condition is a single SELECT");
        assertThat(problem("-- only a comment")).isEqualTo("a condition is a single SELECT");
        assertThat(problem("  ")).isEqualTo("the condition SQL is empty");
    }

    @Test
    void sqlThisReaderCannotTokenizeIsJudgedAsBefore() {
        assertThat(problem("SELECT `a` FROM t")).isNull();
        assertThat(problem("SELECT `a` FROM t; DELETE FROM t")).isEqualTo("a condition is a single statement");
    }
}
