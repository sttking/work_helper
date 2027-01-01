package com.daquv.quvi.service.eval;

import com.daquv.quvi.entity.DbType;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 동질 묶음의 정규형은 리터럴만 다른 SQL 을 같게 만들고 그 밖의 차이는 남긴다. 큰따옴표가 식별자인
 * 방언(ANSI·Oracle·PostgreSQL)과 방언을 모르는 경우에는 큰따옴표로 감싼 이름이 남아, 다른 컬럼을 읽는 두 Eval Case 가
 * 한 묶음으로 합쳐지지 않는다. 큰따옴표가 문자열인 방언(MySQL 계열·BigQuery)에서는 리터럴로 지운다. 감싼 식별자는
 * 글자 그대로 남아, 안의 숫자·대소문자만 다른 두 컬럼도 합쳐지지 않는다. 주석 안의 따옴표는 문자열을 열지 않아, 그 뒤의
 * 다른 테이블을 읽는 두 Eval Case 가 한 묶음으로 합쳐지지 않는다.
 *
 * Rule: TI-I12
 */
class HomogeneousCanonicalFormTest {

    @Test
    void doubleQuotedIdentifiersStayWhereTheyAreIdentifiers() {
        String revenue = "SELECT SUM(\"매출액\") FROM \"거래\" WHERE ym = '202610'";
        String cost = "SELECT SUM(\"비용\") FROM \"거래\" WHERE ym = '202610'";

        for (DbType dialect : new DbType[]{DbType.POSTGRESQL, DbType.ORACLE, null}) {
            assertThat(EvalCaseClassificationService.canonicalize(revenue, dialect))
                    .as("%s", dialect).isNotEqualTo(EvalCaseClassificationService.canonicalize(cost, dialect));
        }
    }

    @Test
    void literalsAloneStillCanonicalizeAlike() {
        assertThat(EvalCaseClassificationService.canonicalize("SELECT SUM(\"매출액\") FROM \"거래\" WHERE ym = '202610'",
                DbType.POSTGRESQL))
                .isEqualTo(EvalCaseClassificationService.canonicalize(
                        "select sum(\"매출액\")  from \"거래\" where ym = '202609'", DbType.POSTGRESQL));
        assertThat(EvalCaseClassificationService.canonicalize("SELECT a FROM t WHERE b = \"x\"", DbType.MYSQL))
                .isEqualTo(EvalCaseClassificationService.canonicalize("SELECT a FROM t WHERE b = \"y\"", DbType.MYSQL));
    }

    @Test
    void digitsAndCaseInsideQuotedIdentifiersAreNotLiterals() {
        assertDistinct("SELECT SUM(\"amount 1\") FROM t", "SELECT SUM(\"amount 2\") FROM t", DbType.POSTGRESQL);
        assertDistinct("SELECT SUM(\"Amount\") FROM t", "SELECT SUM(\"amount\") FROM t", DbType.POSTGRESQL);
        assertDistinct("SELECT SUM(`amount 1`) FROM t", "SELECT SUM(`amount 2`) FROM t", DbType.MYSQL);
        assertDistinct("SELECT SUM([amount 1]) FROM t", "SELECT SUM([amount 2]) FROM t", DbType.MSSQL);
        assertDistinct("SELECT SUM(\"o'x 1\") FROM t WHERE a = '1'",
                "SELECT SUM(\"o'x 2\") FROM t WHERE a = '1'", DbType.ORACLE);
    }

    @Test
    void literalsBesideQuotedIdentifiersStillCanonicalizeAlike() {
        assertThat(EvalCaseClassificationService.canonicalize(
                "SELECT `amount 1` FROM t WHERE b = 10 AND c = \"x\"", DbType.MYSQL))
                .isEqualTo(EvalCaseClassificationService.canonicalize(
                        "select `amount 1` from t where b = 20 and c = \"y\"", DbType.MYSQL));
    }

    @Test
    void anApostropheInsideACommentDoesNotEraseTheSqlAfterIt() {
        assertDistinct("SELECT SUM(amount) -- don't round\nFROM sales WHERE region = 'east'",
                "SELECT SUM(amount) -- don't round\nFROM refunds WHERE region = 'east'", DbType.POSTGRESQL);
        assertDistinct("SELECT SUM(amount) /* don't round */ FROM sales WHERE region = 'east'",
                "SELECT SUM(amount) /* don't round */ FROM refunds WHERE region = 'east'", DbType.POSTGRESQL);
        assertThat(EvalCaseClassificationService.canonicalize(
                "SELECT SUM(amount) -- don't round\nFROM sales WHERE region = 'east'", DbType.POSTGRESQL))
                .isEqualTo(EvalCaseClassificationService.canonicalize(
                        "SELECT SUM(amount) -- don't round\nFROM sales WHERE region = 'west'", DbType.POSTGRESQL));
    }

    @Test
    void commentMarkersInsideLiteralsAreNotComments() {
        assertDistinct("SELECT a FROM t WHERE b = '--x' AND c = 1", "SELECT a FROM t WHERE b = '--x' AND d = 1",
                DbType.POSTGRESQL);
    }

    /** incident 2026-12-31 (#11935) — 리터럴이 수천 자인 Gold SQL 하나가 StackOverflowError 로 분류 전체를 실패시켰다. */
    @Test
    void aVeryLongQuotedPartIsReadToItsEnd() {
        String longText = "가''나".repeat(10_000);
        assertThat(EvalCaseClassificationService.canonicalize(
                "SELECT a FROM t WHERE b = '" + longText + "' AND c = 1", DbType.POSTGRESQL))
                .isEqualTo(EvalCaseClassificationService.canonicalize(
                        "SELECT a FROM t WHERE b = 'x' AND c = 2", DbType.POSTGRESQL));

        String name = "a".repeat(20_000);
        assertDistinct("SELECT \"" + name + "1\" FROM t", "SELECT \"" + name + "2\" FROM t", DbType.POSTGRESQL);
        assertDistinct("SELECT `" + name + "1` FROM t", "SELECT `" + name + "2` FROM t", DbType.MYSQL);
        assertDistinct("SELECT [" + name + "1] FROM t", "SELECT [" + name + "2] FROM t", DbType.MSSQL);
    }

    private static void assertDistinct(String a, String b, DbType dialect) {
        assertThat(EvalCaseClassificationService.canonicalize(a, dialect))
                .as("%s", a).isNotEqualTo(EvalCaseClassificationService.canonicalize(b, dialect));
    }
}
