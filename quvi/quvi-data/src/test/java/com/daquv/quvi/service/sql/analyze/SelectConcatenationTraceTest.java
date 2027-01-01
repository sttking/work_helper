package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sql.analyze.SelectAliasTrace.ColumnEquality;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace.ColumnOwner;
import com.daquv.quvi.service.sql.analyze.SelectAliasTrace.SourceColumn;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 여러 컬럼을 이어 붙인 결과 컬럼은 그 원본 컬럼들을 순서대로 되짚고, 어느 한 컬럼의 값으로
 * 보지 않는다. 조각 하나라도 값을 바꾸는 식이면 되짚지 않는다.
 *
 * <p>조합 코드 역매핑은 이 목록을 등록된 조합 컬럼과 맞춰 본다 — 목록이 틀리면 엉뚱한 사전에서 이름을 찾는다.
 */
@DisplayName("이어 붙인 결과 컬럼 되짚기")
class SelectConcatenationTraceTest {

    private static Map<String, List<SourceColumn>> concat(String sql, String dialect) {
        return SelectAliasTrace.extractConcatenations(SqlAst.parseOne(sql, Dialect.of(dialect)), ColumnOwner.NONE);
    }

    private static List<ColumnEquality> equalities(String sql) {
        return SelectAliasTrace.extractColumnEqualities(SqlAst.parseOne(sql, Dialect.of("postgres")),
                ColumnOwner.NONE);
    }

    private static SourceColumn col(String table, String column) {
        return new SourceColumn(table, column);
    }

    @Test
    @DisplayName("JOIN 으로 흩어진 테이블의 컬럼을 || 로 이어 붙이면 실테이블 컬럼들을 순서대로 되짚는다")
    void pipesAcrossJoinedTables() {
        Map<String, List<SourceColumn>> parts = concat(
                "SELECT b.BR_CD || a.L_CD || a.M_CD || p.S_CD AS 상품, SUM(a.BAL) AS 잔액 "
                        + "FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD JOIN PRD p ON a.PRD_ID = p.PRD_ID "
                        + "GROUP BY b.BR_CD, a.L_CD, a.M_CD, p.S_CD", "postgres");

        assertThat(parts).containsOnlyKeys("상품");
        assertThat(parts.get("상품")).containsExactly(
                col("BR", "BR_CD"), col("ACCT", "L_CD"), col("ACCT", "M_CD"), col("PRD", "S_CD"));
    }

    @Test
    @DisplayName("CONCAT·SQL Server + 도 같은 목록이고, 사이에 낀 문자열은 조각이 아니다")
    void concatFunctionAndPlusGiveTheSameParts() {
        List<SourceColumn> expected = List.of(col("TXN", "LINE_CD"), col("TXN", "PRD_CD"));

        assertThat(concat("SELECT CONCAT(LINE_CD, '-', PRD_CD) AS 상품 FROM TXN", "postgres").get("상품"))
                .isEqualTo(expected);
        assertThat(concat("SELECT LINE_CD + '-' + PRD_CD AS 상품 FROM TXN", "tsql").get("상품"))
                .isEqualTo(expected);
        assertThat(concat("SELECT CAST(LINE_CD AS VARCHAR(2)) + PRD_CD AS 상품 FROM TXN", "tsql").get("상품"))
                .isEqualTo(expected);
    }

    @Test
    @DisplayName("여러 컬럼을 넣은 CONCAT 은 첫 컬럼의 값이 아니다")
    void multiColumnConcatIsNotItsFirstColumn() {
        Map<String, String> single = SelectAliasTrace.extract(
                SqlAst.parseOne("SELECT CONCAT(LINE_CD, PRD_CD) AS 상품 FROM TXN", Dialect.of("postgres")));

        assertThat(single).doesNotContainKey("상품");
    }

    @Test
    @DisplayName("컬럼 하나에 빈 문자열을 붙인 것은 그 컬럼이다")
    void singleColumnWithEmptyStringIsThatColumn() {
        Map<String, String> pg = SelectAliasTrace.extract(
                SqlAst.parseOne("SELECT CONCAT(BRNCH_CD, '') AS 지점 FROM TXN", Dialect.of("postgres")));
        Map<String, String> tsql = SelectAliasTrace.extract(
                SqlAst.parseOne("SELECT BRNCH_CD + '' AS 지점 FROM TXN", Dialect.of("tsql")));

        assertThat(pg).containsEntry("지점", "BRNCH_CD");
        assertThat(tsql).containsEntry("지점", "BRNCH_CD");
    }

    @Test
    @DisplayName("값을 바꾸는 조각이 끼거나 + 가 숫자 덧셈이면 되짚지 않는다")
    void transformedPartsAreNotTraced() {
        assertThat(concat("SELECT RIGHT('00' + LINE_CD, 2) + PRD_CD AS 상품 FROM TXN", "tsql"))
                .doesNotContainKey("상품");
        assertThat(concat("SELECT LINE_CD || SUBSTRING(PRD_CD, 1, 2) AS 상품 FROM TXN", "postgres"))
                .doesNotContainKey("상품");
        assertThat(SelectAliasTrace.extract(
                SqlAst.parseOne("SELECT BRNCH_CD + 1 AS 지점 FROM TXN", Dialect.of("tsql"))))
                .doesNotContainKey("지점");
    }

    @Test
    @DisplayName("파생 테이블이 이어 붙인 컬럼을 바깥에서 부르면 같은 조각이다")
    void derivedTablePassesConcatenationThrough() {
        Map<String, List<SourceColumn>> parts = concat(
                "SELECT x.상품 FROM (SELECT a.L_CD || a.M_CD AS 상품 FROM ACCT a) x", "postgres");

        assertThat(parts.get("상품")).containsExactly(col("ACCT", "L_CD"), col("ACCT", "M_CD"));
    }

    @Test
    @DisplayName("한정자 없는 조각은 스키마가 소속을 하나로 정할 때만 테이블이 붙는다")
    void unqualifiedPartUsesTheSchemaOwner() {
        String sql = "SELECT BR_CD || L_CD AS 상품 FROM ACCT a JOIN BR b ON a.BR_ID = b.BR_ID";
        ColumnOwner owner = (column, candidates) -> "BR_CD".equals(column) ? "BR" : "ACCT";

        List<SourceColumn> unknown = concat(sql, "postgres").get("상품");
        List<SourceColumn> owned = SelectAliasTrace.extractConcatenations(
                SqlAst.parseOne(sql, Dialect.of("postgres")), owner).get("상품");

        assertThat(unknown).containsExactly(col(null, "BR_CD"), col(null, "L_CD"));
        assertThat(owned).containsExactly(col("BR", "BR_CD"), col("ACCT", "L_CD"));
    }

    @Test
    @DisplayName("AND 로 이어진 ON·WHERE 의 컬럼 = 컬럼 만 같은 값으로 모은다 — OR 아래는 아니다")
    void equalitiesComeFromAndOnly() {
        List<ColumnEquality> found = equalities(
                "SELECT 1 FROM ACCT a JOIN BR b ON a.BR_CD = b.BR_CD AND a.USE_YN = 'Y' "
                        + "JOIN PRD p ON (a.PRD_ID = p.PRD_ID OR a.OLD_ID = p.PRD_ID) "
                        + "WHERE a.L_CD = p.L_CD");

        assertThat(found).containsExactly(
                new ColumnEquality(col("ACCT", "L_CD"), col("PRD", "L_CD")),
                new ColumnEquality(col("ACCT", "BR_CD"), col("BR", "BR_CD")));
    }

    @Test
    @DisplayName("SL join 조각은 FROM 에 없는 왼쪽 테이블도 그 이름으로 읽고, 자리표시자는 버린다")
    void fragmentEqualitiesReadTheImplicitLeftTable() {
        List<ColumnEquality> found = SelectAliasTrace.extractFragmentEqualities(
                SqlAst.parseOne("SELECT 1 FROM x_dummy_t LEFT JOIN BR ON ACCT.BR_CD = BR.BR_CD",
                        Dialect.of("postgres")), "x_dummy_t");

        assertThat(found).containsExactly(new ColumnEquality(col("ACCT", "BR_CD"), col("BR", "BR_CD")));
    }
}
