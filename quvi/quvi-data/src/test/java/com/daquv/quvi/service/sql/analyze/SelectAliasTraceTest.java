package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과 컬럼의 별칭이 어느 원본 컬럼에서 왔는가.
 *
 * Purpose: incident (2026-07-16, PR #916) — Code Mapping 역매핑은 헤더 직접 매칭이 실패하면 이 표로
 * 별칭을 되짚는다. 이 모양이 깨지면 <b>별칭을 거치는 코드 컬럼이 통째로 역매핑에서 빠진다</b>.
 * 그때의 회귀 테스트는 표를 손으로 넣어 초록불이었고, 실제 계약은 여기서 잠근다.
 *
 * Purpose: incident (2026-09-16, PoC 케이스 22) — 같은 행을 주는 질의가 <b>모양만 달라</b> 갈렸다.
 * 인라인뷰로 한 겹 감싸면(오라클은 별칭을 요구하지 않는다) 코드값이 이름으로 바뀌지 않았고,
 * {@code *} 는 그것만으로도 표를 통째로 비웠다.
 *
 * Purpose: incident (2026-10-01) — {@code NVL(C.AMT,0) AS AMT} 의 라벨이 SQL 이
 * 읽은 테이블이 아니라 같은 컬럼명을 가진 다른 테이블의 것으로 붙었다. 컬럼명만 되짚고 소속 테이블은
 * 버렸기 때문이다 — {@link SelectAliasTrace#extractTables} 가 그 소속을 잠근다.
 *
 * Purpose: incident (2026-10-29, #2543 케이스 57) — CTE 를 별칭으로 부르면({@code FROM lvl1 l}) 한정자 {@code l} 이
 * 문맥에 없어 실테이블 별칭으로 읽혔고, 원천이 CTE 안의 별칭 이름이 됐다. gold 의 코드값만 이름으로 바뀌지 않아
 * 채점이 갈렸다.
 */
@DisplayName("별칭 되짚기 — 결과 컬럼 → 원본 컬럼")
class SelectAliasTraceTest {

    private static Map<String, String> trace(String sql) {
        return SelectAliasTrace.extract(SqlAst.parseOne(sql, Dialect.of("postgres")));
    }

    private static Map<String, String> tables(String sql) {
        return SelectAliasTrace.extractTables(SqlAst.parseOne(sql, Dialect.of("oracle")));
    }

    @Test
    @DisplayName("incident — 한정자가 가리키는 실테이블이 그 결과 컬럼의 소속이다")
    void qualifierResolvesToItsRealTable() {
        Map<String, String> tables = tables("SELECT NVL(C.AMT, 0) AS AMT, D.AMT AS OD_AM "
                + "FROM RECEIPT_DTL C JOIN ORDER_DTL D ON C.ID = D.ID");

        assertThat(tables).containsEntry("amt", "RECEIPT_DTL").containsEntry("od_am", "ORDER_DTL");
    }

    @Test
    @DisplayName("별칭 없는 테이블은 제 이름이 한정자다")
    void unaliasedTableQualifiesByItsName() {
        assertThat(tables("SELECT RECEIPT_DTL.AMT FROM RECEIPT_DTL JOIN ORDER_DTL ON 1 = 1"))
                .containsEntry("amt", "RECEIPT_DTL");
    }

    @Test
    @DisplayName("한정자 없는 컬럼은 소스가 실테이블 하나일 때만 소속이 정해진다")
    void unqualifiedColumnBelongsOnlyToASoleTable() {
        assertThat(tables("SELECT AMT FROM RECEIPT_DTL")).containsEntry("amt", "RECEIPT_DTL");
        assertThat(tables("SELECT AMT FROM RECEIPT_DTL C JOIN ORDER_DTL D ON C.ID = D.ID"))
                .doesNotContainKey("amt");
    }

    @Test
    @DisplayName("집계를 거쳐도 소속은 남는다 — 값만 변환됐지 테이블은 그대로다")
    void aggregateKeepsItsTable() {
        String sql = "SELECT SUM(C.AMT) AS AMT FROM RECEIPT_DTL C JOIN ORDER_DTL D ON C.ID = D.ID";

        assertThat(tables(sql)).containsEntry("amt", "RECEIPT_DTL");
        assertThat(SelectAliasTrace.extract(SqlAst.parseOne(sql, Dialect.of("oracle"))))
                .doesNotContainKey("amt");
    }

    @Test
    @DisplayName("파생 테이블·CTE 를 거쳐도 안쪽 실테이블까지 되짚는다")
    void resolvesTableThroughDerivedTableAndCte() {
        assertThat(tables("SELECT X.AM FROM (SELECT C.AMT AS AM FROM RECEIPT_DTL C "
                + "JOIN ORDER_DTL D ON C.ID = D.ID) X"))
                .containsEntry("am", "RECEIPT_DTL");
        assertThat(tables("WITH A AS (SELECT D.AMT FROM RECEIPT_DTL C JOIN ORDER_DTL D ON C.ID = D.ID) "
                + "SELECT AMT FROM A"))
                .containsEntry("amt", "ORDER_DTL");
    }

    @Test
    @DisplayName("WHERE 절 구성과 무관하게 전 projection 을 되짚는다")
    void mapsEveryProjectionRegardlessOfWhere() {
        // WHERE 에 코드 컬럼 술어가 하나, SELECT 에는 코드 컬럼이 둘인 형태.
        Map<String, String> trace =
                trace("SELECT acct_dv AS acct_cls, bank_cd AS bank_nm FROM acct WHERE acct_dv = '02'");

        assertThat(trace)
                .containsEntry("acct_cls", "acct_dv")
                // WHERE 에 없는 bank_cd 도 똑같이 되짚힌다 — 판정 재료는 결과 컬럼뿐이다.
                .containsEntry("bank_nm", "bank_cd");
    }

    @Test
    @DisplayName("별칭 키는 소문자다 — DB 가 인용하지 않은 별칭을 접는다")
    void aliasKeysAreLowercase() {
        assertThat(trace("SELECT bank_cd AS BANK_NM FROM acct")).containsEntry("bank_nm", "bank_cd");
    }

    @Test
    @DisplayName("집계를 거친 자리는 빠진다 — 값이 변환되어 원본 코드가 아니다")
    void aggregatedProjectionsAreExcluded() {
        Map<String, String> trace = trace("SELECT bank_cd AS bank_nm, COUNT(*) AS cnt, "
                + "MAX(acct_dv) AS last_dv FROM acct GROUP BY bank_cd");

        assertThat(trace).containsEntry("bank_nm", "bank_cd")
                .doesNotContainKey("cnt").doesNotContainKey("last_dv");
    }

    @Test
    @DisplayName("윈도우 함수도 빠진다")
    void windowFunctionsAreExcluded() {
        assertThat(trace("SELECT bank_cd AS bank_nm, "
                + "ROW_NUMBER() OVER (PARTITION BY bank_cd ORDER BY amt) AS rn FROM acct"))
                .containsEntry("bank_nm", "bank_cd").doesNotContainKey("rn");
    }

    @Test
    @DisplayName("파생 테이블을 거친 별칭도 최종 원본까지 되짚는다")
    void resolvesThroughADerivedTable() {
        Map<String, String> trace = trace("SELECT x.bank_nm, x.total FROM ("
                + "  SELECT bank_cd AS bank_nm, SUM(amt) AS total FROM acct GROUP BY bank_cd) x");

        assertThat(trace).containsEntry("bank_nm", "bank_cd");
    }

    @Test
    @DisplayName("안쪽에서 집계라 빠진 별칭은 바깥에서 자기 이름으로 되살아난다")
    void innerAggregateReappearsAsIdentityOutside() {
        // 표에 실렸다는 사실만으로 "역매핑 대상" 이 되지는 않는다 — 안전은 호출자가 등록된 코드
        // 컬럼 공간으로 거르는 데서 온다. 이 identity 항목이 사라지면 그건 계약 변경이다.
        assertThat(trace("SELECT x.bank_nm, x.total FROM ("
                + "  SELECT bank_cd AS bank_nm, SUM(amt) AS total FROM acct GROUP BY bank_cd) x"))
                .containsEntry("total", "total");
    }

    @Test
    @DisplayName("CTE 를 거친 별칭도 되짚는다 — 앞 CTE 가 뒤 CTE 에 보인다")
    void resolvesThroughChainedCtes() {
        Map<String, String> trace = trace("WITH a AS (SELECT bank_cd AS bank_nm FROM acct), "
                + "b AS (SELECT bank_nm AS nm FROM a) SELECT nm FROM b");

        assertThat(trace).containsEntry("nm", "bank_cd");
    }

    @Test
    @DisplayName("캐스트는 값을 옮기지 않는다 — 그대로 되짚는다")
    void castIsTransparent() {
        assertThat(trace("SELECT CAST(bank_cd AS TEXT) AS bank_nm FROM acct"))
                .containsEntry("bank_nm", "bank_cd");
    }

    @Test
    @DisplayName("simple CASE 는 대상만 되짚고 searched CASE 는 빠진다")
    void simpleCaseIsTracedSearchedCaseIsNot() {
        assertThat(trace("SELECT CASE bank_cd WHEN '1' THEN 'A' ELSE 'B' END AS bank_nm FROM acct"))
                .containsEntry("bank_nm", "bank_cd");
        assertThat(trace("SELECT CASE WHEN bank_cd = '1' THEN 'A' ELSE 'B' END AS bank_nm FROM acct"))
                .doesNotContainKey("bank_nm");
    }

    @Test
    @DisplayName("집합 연산은 첫 갈래가 헤더를 정한다")
    void setOperationUsesTheFirstBranch() {
        assertThat(trace("SELECT bank_cd AS bank_nm FROM acct UNION SELECT other AS bank_nm FROM t"))
                .containsEntry("bank_nm", "bank_cd");
    }

    @Test
    @DisplayName("별칭 없는 컬럼은 제 이름이 키다")
    void unaliasedColumnKeysOnItsOwnName() {
        assertThat(trace("SELECT bank_cd FROM acct")).containsEntry("bank_cd", "bank_cd");
    }

    @Test
    @DisplayName("실테이블의 `*` 는 표에 들어가지 않는다 — 컬럼 목록을 모른다")
    void starOverARealTableStaysEmpty() {
        assertThat(trace("SELECT * FROM acct")).isEmpty();
        assertThat(trace("SELECT t.* FROM acct t")).isEmpty();
    }

    @Test
    @DisplayName("별칭 없는 파생 테이블을 거친 컬럼도 되짚는다")
    void resolvesThroughAnUnaliasedDerivedTable() {
        assertThat(trace("SELECT bank_nm FROM (SELECT bank_cd AS bank_nm FROM acct)"))
                .containsEntry("bank_nm", "bank_cd");
    }

    @Test
    @DisplayName("파생 테이블의 `*` 는 그 표로 펼쳐진다")
    void starOverADerivedTableExpands() {
        assertThat(trace("SELECT * FROM (SELECT bank_cd AS bank_nm FROM acct) x"))
                .containsEntry("bank_nm", "bank_cd");
        assertThat(trace("SELECT * FROM (SELECT bank_cd AS bank_nm FROM acct)"))
                .containsEntry("bank_nm", "bank_cd");
    }

    @Test
    @DisplayName("CTE 의 `t.*` 도 그 표로 펼쳐진다")
    void qualifiedStarOverACteExpands() {
        assertThat(trace("WITH a AS (SELECT bank_cd AS bank_nm FROM acct) SELECT a.* FROM a"))
                .containsEntry("bank_nm", "bank_cd");
    }

    @Test
    @DisplayName("`*` 로 펼쳐도 집계·윈도우 자리는 여전히 빠진다")
    void expandedStarStillExcludesTransformedValues() {
        Map<String, String> trace = trace("SELECT * FROM ("
                + "  SELECT bank_cd AS bank_nm, RANK() OVER (ORDER BY amt DESC) AS rn FROM acct)"
                + " WHERE rn <= 5");

        assertThat(trace).containsEntry("bank_nm", "bank_cd").doesNotContainKey("rn");
    }

    @Test
    @DisplayName("incident — 별칭을 단 CTE 참조도 CTE 안의 원본 컬럼까지 되짚는다")
    void resolvesThroughAnAliasedCteReference() {
        String sql = "WITH base AS (SELECT t.branch_cd AS rc_cd FROM sales t) "
                + "SELECT b.rc_cd AS val FROM base b";

        assertThat(trace(sql)).containsEntry("val", "branch_cd");
        assertThat(tables(sql)).containsEntry("val", "sales");
    }

    @Test
    @DisplayName("같은 CTE 를 두 별칭으로 부르면 각 별칭이 그 CTE 를 가리킨다")
    void eachAliasOfTheSameCtePointsAtIt() {
        Map<String, String> trace = trace("WITH base AS (SELECT bank_cd AS cd, cust_id FROM acct) "
                + "SELECT a.cd AS from_cd, b.cd AS to_cd FROM base a JOIN base b ON a.cust_id = b.cust_id");

        assertThat(trace).containsEntry("from_cd", "bank_cd").containsEntry("to_cd", "bank_cd");
    }

    @Test
    @DisplayName("여러 단계 CTE 를 단계마다 별칭으로 불러도 끝까지 되짚는다")
    void resolvesThroughChainedCtesEachCalledByAlias() {
        String sql = "WITH lvl1 AS (SELECT a.branch_cd AS grp_val FROM sales a), "
                + "lvl2 AS (SELECT l.grp_val AS v FROM lvl1 l) "
                + "SELECT m.v AS 값 FROM lvl2 m";

        assertThat(trace(sql)).containsEntry("값", "branch_cd");
        assertThat(tables(sql)).containsEntry("값", "sales");
    }

    @Test
    @DisplayName("별칭을 단 CTE 의 `t.*` 도 그 표로 펼쳐진다")
    void qualifiedStarOverAnAliasedCteExpands() {
        assertThat(trace("WITH a AS (SELECT bank_cd AS bank_nm FROM acct) SELECT x.* FROM a x"))
                .containsEntry("bank_nm", "bank_cd");
    }

    @Test
    @DisplayName("집합 연산 머리의 WITH 도 첫 갈래의 문맥이다 — 별칭이 있든 없든")
    void firstBranchOfASetOperationSeesTheStatementCtes() {
        // 문장 머리의 WITH 는 첫 SELECT 가 아니라 집합 연산에 붙는다.
        assertThat(trace("WITH base AS (SELECT bank_cd AS cd FROM acct) "
                + "SELECT cd AS val FROM base UNION ALL SELECT bank_cd FROM acct_hist"))
                .containsEntry("val", "bank_cd");
        assertThat(trace("WITH base AS (SELECT bank_cd AS cd FROM acct) "
                + "SELECT b.cd AS val FROM base b UNION ALL SELECT bank_cd FROM acct_hist"))
                .containsEntry("val", "bank_cd");
    }

    @Test
    @DisplayName("CTE 별칭은 그 SELECT 안에서만 같은 이름의 CTE 를 가린다")
    void aCteAliasShadowsASameNamedCteOnlyInsideItsSelect() {
        // c 안의 b 는 CTE a 의 별칭이고, 바깥의 b 는 CTE b 그대로다.
        Map<String, String> trace = trace("WITH a AS (SELECT bank_cd AS v FROM acct), "
                + "b AS (SELECT cust_cd AS v FROM cust), "
                + "c AS (SELECT b.v AS w FROM a b) "
                + "SELECT c.w, b.v AS bv FROM c JOIN b ON 1 = 1");

        assertThat(trace).containsEntry("w", "bank_cd").containsEntry("bv", "cust_cd");
    }
}
