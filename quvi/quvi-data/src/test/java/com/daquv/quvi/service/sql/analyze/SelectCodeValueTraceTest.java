package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 별칭 되짚기가 못 짚는 searched CASE 결과 컬럼도, 갈래가 상수이거나 모두 같은 컬럼 하나면 그
 * 컬럼으로 본다. 다른 컬럼·계산식이 섞이면 정하지 않는다. 상수 결과 컬럼은 문장의 조건이 무엇이든 추론하지 않는다.
 * 이 추론은 역매핑만 읽는다 — 별칭 되짚기·Masking 되짚기에는 나타나지 않는다.
 *
 * Purpose: incident (2026-10-29, #2543 케이스 19·31) — gold 와 pred 가 같은 곳을 가리켜도 한쪽이 searched CASE 면
 * 그쪽만 코드값으로 남아 채점이 갈렸다.
 *
 * Rule: CM-I7
 */
@DisplayName("역매핑 추론 — searched CASE → 원본 컬럼")
class SelectCodeValueTraceTest {

    private static Expression parse(String sql) {
        return SqlAst.parseOne(sql, Dialect.of("oracle"));
    }

    private static Map<String, String> inferred(String sql) {
        return SelectAliasTrace.extractCodeValueTrace(parse(sql));
    }

    @Test
    @DisplayName("상수 결과 컬럼은 WHERE·ON 이 같은 상수를 어느 컬럼에 걸어도 추론하지 않는다")
    void aConstantIsNeverInferred() {
        // 문장이 같은 값을 한 컬럼에 걸었다는 것은 결과 컬럼이 그 컬럼이라는 뜻이 아니다(SELECT 1 AS FLAG ... WHERE LEVEL = 1).
        assertThat(inferred("SELECT '00001' AS 매장코드, SUM(A.AMT) AS AMT FROM TB_SALES A "
                + "WHERE A.STORE_CD = '00001' AND A.YMD >= '20260101'")).isEmpty();
        assertThat(inferred("SELECT '00001' AS CD FROM TB_SALES A JOIN TB_PD P "
                + "ON P.STORE_CD = A.STORE_CD AND P.STORE_CD = '00001'")).isEmpty();
        assertThat(inferred("WITH B AS (SELECT '00001' AS CD, AMT FROM TB_SALES WHERE STORE_CD = '00001') "
                + "SELECT X.CD AS 매장코드, X.AMT FROM B X")).isEmpty();
    }

    @Test
    @DisplayName("searched CASE 의 갈래가 상수이거나 모두 같은 컬럼이면 그 컬럼이다")
    void aSearchedCaseOverOneColumnAndConstantsIsThatColumn() {
        assertThat(inferred("SELECT CASE WHEN A.ONLINE_YN = 'Y' THEN '4' ELSE A.BRANCH_CD END AS 지점코드 "
                + "FROM TB_ORDER A"))
                .containsEntry("지점코드", "BRANCH_CD");
        assertThat(inferred("SELECT CASE WHEN A.AMT > 0 THEN A.BRANCH_CD WHEN A.AMT < 0 THEN A.BRANCH_CD "
                + "END AS RC FROM TB_ORDER A"))
                .containsEntry("rc", "BRANCH_CD");
    }

    @Test
    @DisplayName("searched CASE 에 다른 컬럼·계산식이 섞이거나 컬럼 갈래가 없으면 정하지 않는다")
    void aSearchedCaseMixingOtherValuesDecidesNothing() {
        assertThat(inferred("SELECT CASE WHEN A.ONLINE_YN = 'Y' THEN A.ONLINE_BRANCH_CD ELSE A.BRANCH_CD END AS RC "
                + "FROM TB_ORDER A")).isEmpty();
        assertThat(inferred("SELECT CASE WHEN A.ONLINE_YN = 'Y' THEN A.BRANCH_CD * 10 ELSE A.BRANCH_CD END "
                + "AS RC FROM TB_ORDER A")).isEmpty();
        assertThat(inferred("SELECT CASE WHEN A.ONLINE_YN = 'Y' THEN '1' ELSE '2' END AS RC FROM TB_ORDER A")).isEmpty();
    }

    @Test
    @DisplayName("별칭 되짚기·Masking 되짚기에는 추론이 나타나지 않는다")
    void theInferenceStaysOutOfTheSharedTraces() {
        String sql = "SELECT CASE WHEN A.ONLINE_YN = 'Y' THEN '4' ELSE A.BRANCH_CD END AS RC FROM TB_ORDER A";
        assertThat(SelectAliasTrace.extract(parse(sql))).doesNotContainKey("rc");
        assertThat(SelectAliasTrace.extractForMasking(parse(sql))).containsEntry("rc", "");
        assertThat(SelectAliasTrace.extractTables(parse(sql))).doesNotContainKey("rc");
    }

    @Test
    @DisplayName("별칭 되짚기가 이미 짚은 결과 컬럼은 싣지 않는다")
    void columnsTheAliasTraceAlreadyResolvesAreNotRepeated() {
        assertThat(inferred("SELECT A.BRANCH_CD AS PD, "
                + "CASE WHEN A.ONLINE_YN = 'Y' THEN '4' ELSE A.BRANCH_CD END AS RC FROM TB_ORDER A"))
                .containsOnlyKeys("rc");
    }
}
