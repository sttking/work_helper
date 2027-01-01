package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.service.eval.derive.ResultDerivability;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과 비교가 EX 대비 무엇을 더 판정하는지는 산문으로 설명돼 있고(사람이 읽는 여섯
 *          묶음: 가로/세로 · 합계행 · 집계 단위 · roll-up 거부 · 선언되지 않은 행 · 조회 범위), 그 설명의 54 개 자리가
 *          실제로 그 판정을 낸다. **설명과 구현이 갈라지면 여기가 빨개진다** — 격자를 문서 옆에 데이터로
 *          두면 다시 돌리는 사람이 없어 조용히 썩는다(관측: 합계행 판정이 하루 동안 문서에만 옛 값으로
 *          남았고, AVG roll-up 회귀가 며칠 동안 드러나지 않았다).
 *          되는 쪽과 안 되는 쪽을 짝으로 덮는 것이 이 격자의 설계다 — 되는 쪽만 있으면 경계를 넓히는
 *          변경이 통과하고, 그 방향의 오류가 거짓 통과다.
 *          (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: SE-C1, SE-I75, SE-I75b, SE-I76, SE-I77, SE-I78, SE-I81
 */
class ResultComparisonMatrixTest {

    /** 저작된 가산성. `재고.물량` 은 일부러 비워 둔다 — 미선언 경로를 밟는 자리가 필요하다. */
    private static final Map<String, ColumnAdditivity> CATALOG = Map.of(
            "전표.금액", ColumnAdditivity.ADDITIVE,
            "전표.이익금액", ColumnAdditivity.ADDITIVE,
            "전표.매출금액", ColumnAdditivity.ADDITIVE,
            "전표.수수료", ColumnAdditivity.ADDITIVE,
            "통계.총소득", ColumnAdditivity.ADDITIVE,
            "잔고.잔액", ColumnAdditivity.SEMI_ADDITIVE,
            "지표.이익률", ColumnAdditivity.NON_ADDITIVE);

    static final ResultDerivability.AdditivityLookup LOOKUP =
            (table, column) -> Optional.ofNullable(CATALOG.get(table + "." + column));

    record Case(String name, Verdict expected, String goldSql, String predSql,
                        List<String> gold, List<String> pred) {
        @Override
        public String toString() {
            return name;
        }
    }

    private static Case c(String name, Verdict expected, String goldSql, String predSql,
                          List<String> gold, List<String> pred) {
        return new Case(name, expected, goldSql, predSql, gold, pred);
    }

    private static List<String> rows(String... lines) {
        return List.of(lines);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("cases")
    void verdict(Case c) {
        SqlEvalResult ev = ResultComparison.compare(c.goldSql(), c.predSql(), "postgres",
                read(c.gold()), read(c.pred()), EvalOptions.builder().build(), LOOKUP);

        assertThat(ev.getVerdict()).isEqualTo(c.expected());
    }

    /**
     * 방언은 필수다. gold 는 이미 그 소스에서 실행된 뒤라 방언이 알려져 있고, 모르는 채로 근사 방언으로
     * 읽으면 판정이 조용히 달라진다 — 근사가 파싱 실패보다 위험하다는 것이 sqlast 이식의 전제다.
     */
    @org.junit.jupiter.api.Test
    void aMissingOrUnportedDialectIsRefusedNotApproximated() {
        Case any = cases().get(0);
        for (String token : new String[]{null, "", "tibero"}) {
            assertThat(org.assertj.core.api.Assertions.catchThrowable(
                    () -> ResultComparison.compare(any.goldSql(), any.predSql(), token,
                            read(any.gold()), read(any.pred()), EvalOptions.builder().build(), LOOKUP)))
                    .as("dialect=%s", token)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    /**
     * Range 로 갈릴 자리를 option 이 정해 뒀으면 option 이 판정한다 — true 면 Pass(자른 것은 정규화 기록에 남는다),
     * false 면 이 축을 보지 않아 원래 판정(여기서는 행 수 Fail)이다.
     */
    @org.junit.jupiter.api.Test
    void allowWiderRangeDecidesWhatWouldBeRange() {
        Case r1 = cases().stream().filter(c -> c.name().equals("r1_range_wider_month")).findFirst().orElseThrow();

        SqlEvalResult allowed = ResultComparison.compare(r1.goldSql(), r1.predSql(), "postgres",
                read(r1.gold()), read(r1.pred()), EvalOptions.builder().allowWiderRange(true).build(), LOOKUP);
        SqlEvalResult refused = ResultComparison.compare(r1.goldSql(), r1.predSql(), "postgres",
                read(r1.gold()), read(r1.pred()), EvalOptions.builder().allowWiderRange(false).build(), LOOKUP);

        assertThat(allowed.getVerdict()).isEqualTo(Verdict.PASS);
        assertThat(allowed.getNormalizations()).anyMatch(n -> n.contains("gold 범위로 잘라 비교"));
        assertThat(refused.getVerdict()).isEqualTo(Verdict.FAIL);
    }

    /**
     * 빈 gold 는 무엇보다 먼저 Fail 이다 — 행 수가 달라 roll-up 으로 넘어가면 HAVING 처럼 roll-up 이 성립하지 않는
     * gold 는 Undecidable 이 되어, 호출자가 빈 gold 를 미리 거르느냐에 따라 같은 쌍의 판정이 갈린다.
     */
    @Test
    void anEmptyGoldFailsBeforeRowCountsGoToRollUp() {
        Case e1 = cases().stream().filter(c -> c.name().equals("e1_having")).findFirst().orElseThrow();

        SqlEvalResult ev = ResultComparison.compare(e1.goldSql(), e1.predSql(), "postgres",
                read(rows(e1.gold().get(0))), read(e1.pred()), EvalOptions.builder().build(), LOOKUP);

        assertThat(ev.getVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(ev.getCategory()).isEqualTo(SqlEvalResult.Category.BOTH_EMPTY);
    }

    static List<Case> cases() {
        return List.of(

            // — 가로/세로
            // 가로/세로 — 월을 컬럼으로 편 gold vs 행으로 나열한 pred
            c("a1_pivot", Verdict.PASS,
              "SELECT 계정과목, SUM(CASE WHEN 월 = '1' THEN 금액 END) AS \"1월\", SUM(CASE WHEN 월 = '2' THEN 금액 END) AS \"2월\", SUM(CASE WHEN 월 = '3' THEN 금액 END) AS \"3월\" FROM 전표 GROUP BY 계정과목",
              "SELECT 계정과목, 월, SUM(금액) AS 금액 FROM 전표 GROUP BY 계정과목, 월",
              rows("계정과목,1월,2월,3월", "매출,100,120,90", "매입,40,50,45"),
              rows("계정과목,월,금액", "매출,1,100", "매출,2,120", "매출,3,90", "매입,1,40", "매입,2,50", "매입,3,45")),
            // 가로/세로 — 피벗을 CASE WHEN 이 아니라 FILTER 절로 쓴 gold
            c("a1b_pivot_filter_syntax", Verdict.PASS,
              "SELECT 계정과목, SUM(금액) FILTER (WHERE 월 = '1') AS \"1월\", SUM(금액) FILTER (WHERE 월 = '2') AS \"2월\", SUM(금액) FILTER (WHERE 월 = '3') AS \"3월\" FROM 전표 GROUP BY 계정과목",
              "SELECT 계정과목, 월, SUM(금액) AS 금액 FROM 전표 GROUP BY 계정과목, 월",
              rows("계정과목,1월,2월,3월", "매출,100,120,90", "매입,40,50,45"),
              rows("계정과목,월,금액", "매출,1,100", "매출,2,120", "매출,3,90", "매입,1,40", "매입,2,50", "매입,3,45")),
            // 가로/세로 — 피벗식이 CTE 안에 있고 바깥은 읽기만 한다
            c("a2_pivot_in_cte", Verdict.PASS,
              "WITH 월별 AS ( SELECT 계정과목, SUM(CASE WHEN 월 = '1' THEN 금액 END) AS \"1월\", SUM(CASE WHEN 월 = '2' THEN 금액 END) AS \"2월\" FROM 전표 GROUP BY 계정과목 ) SELECT 계정과목, \"1월\", \"2월\" FROM 월별",
              "SELECT 계정과목, 월, SUM(금액) AS 금액 FROM 전표 GROUP BY 계정과목, 월",
              rows("계정과목,1월,2월", "매출,100,120", "매입,40,50"),
              rows("계정과목,월,금액", "매출,1,100", "매출,2,120", "매입,1,40", "매입,2,50")),

            // — 합계행
            // 행 포함 범위 — gold 에만 합계행이 있다
            c("a3_summary_row", Verdict.PASS,
              "SELECT COALESCE(부서, '합계') AS 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY ROLLUP(부서)",
              "SELECT 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY 부서",
              rows("부서,금액", "영업,100", "관리,50", "합계,150"),
              rows("부서,금액", "영업,100", "관리,50")),
            // 행 포함 범위 — 양쪽 다 합계행이 있는데 라벨 표기가 다르다(COALESCE vs GROUPING)
            c("a4_total_row_both_notations", Verdict.PASS,
              "SELECT COALESCE(부서, '합계') AS 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY ROLLUP(부서)",
              "SELECT CASE WHEN GROUPING(부서) = 1 THEN '전체' ELSE 부서 END AS 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY ROLLUP(부서)",
              rows("부서,금액", "영업,100", "관리,50", "합계,150"),
              rows("부서,금액", "영업,100", "관리,50", "전체,150")),
            // 행 포함 범위 — GROUPING SETS 가 선언한 부분합행이 gold 에만 있다
            c("a5_grouping_sets_subtotal", Verdict.PASS,
              "SELECT 부서, 계정과목, SUM(금액) AS 금액 FROM 전표 GROUP BY GROUPING SETS ((부서, 계정과목), (부서))",
              "SELECT 부서, 계정과목, SUM(금액) AS 금액 FROM 전표 GROUP BY 부서, 계정과목",
              rows("부서,계정과목,금액", "영업,매출,100", "영업,매입,30", "영업,,130", "관리,매출,50", "관리,,50"),
              rows("부서,계정과목,금액", "영업,매출,100", "영업,매입,30", "관리,매출,50")),
            // 행 포함 범위 — 합계행을 UNION ALL 가지로 손수 붙인 gold
            c("a6_union_all_total", Verdict.PASS,
              "SELECT 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY 부서 UNION ALL SELECT '합계', SUM(금액) FROM 전표",
              "SELECT 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY 부서",
              rows("부서,금액", "영업,100", "관리,50", "합계,150"),
              rows("부서,금액", "영업,100", "관리,50")),
            // 행 포함 범위 — 가지의 상수 키가 여럿이어도 그 지역의 상세 행은 비교에 남는다
            c("a6_union_all_subtotal_wrong_detail", Verdict.FAIL,
              "SELECT 지역, 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY 지역, 부서 UNION ALL SELECT '서울', '소계', SUM(금액) FROM 전표 WHERE 지역 = '서울'",
              "SELECT 지역, 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY 지역, 부서 UNION ALL SELECT '서울', '소계', SUM(금액) FROM 전표 WHERE 지역 = '서울'",
              rows("지역,부서,금액", "서울,영업,100", "서울,관리,50", "부산,영업,30", "서울,소계,150"),
              rows("지역,부서,금액", "서울,영업,999", "서울,관리,50", "부산,영업,30", "서울,소계,1049")),
            // 행 포함 범위 — 두 가지가 같은 상수를 놓은 자리는 합계행을 가리지 않는다
            c("a6_union_all_shared_constant", Verdict.PASS,
              "SELECT '2024-01' AS 월, 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY 부서 UNION ALL SELECT '2024-01', '합계', SUM(금액) FROM 전표",
              "SELECT '2024-01' AS 월, 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY 부서",
              rows("월,부서,금액", "2024-01,영업,100", "2024-01,관리,50", "2024-01,합계,150"),
              rows("월,부서,금액", "2024-01,영업,100", "2024-01,관리,50")),
            // 행 포함 범위 — 상수 라벨 가지가 다른 소스를 읽으면 합계행이 아니라 답의 한 행이다
            c("a6_union_all_other_source_wrong_value", Verdict.FAIL,
              "SELECT 지역, SUM(금액) AS 금액 FROM 국내 GROUP BY 지역 UNION ALL SELECT '해외', SUM(금액) FROM 해외",
              "SELECT 지역, SUM(금액) AS 금액 FROM 국내 GROUP BY 지역 UNION ALL SELECT '해외', SUM(금액) FROM 해외",
              rows("지역,금액", "서울,100", "부산,50", "해외,70"),
              rows("지역,금액", "서울,100", "부산,50", "해외,999")),

            // — 집계 단위
            // 집계 단위 — gold 는 계정+계좌, pred 는 계정. 측정값은 가산(매출)
            c("b1_rollup_sum", Verdict.GRAIN_MISMATCH,
              "SELECT 계정코드, 계좌번호, SUM(금액) AS 금액 FROM 전표 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // 굵기 방향 — pred 가 더 세밀하다(PRED_FINER)
            c("f1_pred_finer", Verdict.GRAIN_MISMATCH,
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              "SELECT 계정코드, 계좌번호, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              rows("계정코드,금액", "1010,150", "1020,70"),
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70")),
            // roll-up COUNT(*) — 세밀한 쪽도 집계다. 건수를 더한다
            c("c1_count_star", Verdict.GRAIN_MISMATCH,
              "SELECT 계정코드, 계좌번호, COUNT(*) AS 건수 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, COUNT(*) AS 건수 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,건수", "1010,A1,2", "1010,A2,3", "1020,B1,4"),
              rows("계정코드,건수", "1010,5", "1020,4")),
            // roll-up COUNT(컬럼) — 세밀한 쪽이 집계가 아닌 원시 행이다
            c("c2_count_column_over_raw", Verdict.GRAIN_MISMATCH,
              "SELECT 계정코드, 계좌번호, 금액 FROM 전표 WHERE 연도 = 2025",
              "SELECT 계정코드, COUNT(금액) AS 건수 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,건수", "1010,2", "1020,1")),
            // roll-up AVG — 세밀한 쪽이 원시 행이라 행 평균으로 계산한다
            c("c3_avg_over_raw", Verdict.GRAIN_MISMATCH,
              "SELECT 지점, 금액 FROM 전표 WHERE 연도 = 2025",
              "SELECT 지점, AVG(금액) AS 평균 FROM 전표 WHERE 연도 = 2025 GROUP BY 지점",
              rows("지점,금액", "서울,100", "서울,200", "부산,60"),
              rows("지점,평균", "서울,150", "부산,60")),
            // 집계 단위 — 평균. 세밀한 쪽이 합계·건수를 같이 싣고 있다
            c("b2_rollup_avg", Verdict.GRAIN_MISMATCH,
              "SELECT 지점, 월, SUM(금액) AS 합계, COUNT(금액) AS 건수, AVG(금액) AS 평균 FROM 전표 GROUP BY 지점, 월",
              "SELECT 지점, AVG(금액) AS 평균 FROM 전표 GROUP BY 지점",
              rows("지점,월,합계,건수,평균", "서울,1,300,3,100", "서울,2,500,2,250", "부산,1,200,2,100", "부산,2,100,1,100"),
              rows("지점,평균", "서울,160", "부산,100")),
            // roll-up MIN·MAX — 가산성을 묻지 않는다
            c("c4_min_max", Verdict.GRAIN_MISMATCH,
              "SELECT 계정코드, 계좌번호, MIN(금액) AS 최소, MAX(금액) AS 최대 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, MIN(금액) AS 최소, MAX(금액) AS 최대 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,최소,최대", "1010,A1,10,40", "1010,A2,20,90", "1020,B1,5,5"),
              rows("계정코드,최소,최대", "1010,10,90", "1020,5,5")),
            // roll-up SUM(a)/SUM(b) — 분자·분모가 세밀한 쪽에 실려 있어야 한다
            c("c5_ratio_of_sums", Verdict.GRAIN_MISMATCH,
              "SELECT 계정코드, 계좌번호, SUM(이익금액) AS 이익, SUM(매출금액) AS 매출 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, SUM(이익금액) / SUM(매출금액) AS 이익률 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,이익,매출", "1010,A1,30,100", "1010,A2,20,100", "1020,B1,25,50"),
              rows("계정코드,이익률", "1010,0.25", "1020,0.5")),
            // 비율 ✓ — 리터럴 배수(×100)를 벗겨 내고 roll-up 한다
            c("i11_ratio_literal_scale", Verdict.GRAIN_MISMATCH,
              "SELECT 계정코드, 계좌번호, SUM(이익금액) AS 이익, SUM(매출금액) AS 매출 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, SUM(이익금액) / SUM(매출금액) * 100 AS 이익률 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,이익,매출", "1010,A1,30,100", "1010,A2,20,100", "1020,B1,25,50"),
              rows("계정코드,이익률", "1010,25", "1020,50")),
            // 반가산 ✓ — 잔액은 계좌 축을 빼고 roll-up 할 수 있다
            c("i2_semi_additive_non_time_axis", Verdict.GRAIN_MISMATCH,
              "SELECT 지점, 계좌, SUM(잔액) AS 잔액 FROM 잔고 WHERE 기준일 = '2025-03-31' GROUP BY 지점, 계좌",
              "SELECT 지점, SUM(잔액) AS 잔액 FROM 잔고 WHERE 기준일 = '2025-03-31' GROUP BY 지점",
              rows("지점,계좌,잔액", "서울,A1,100", "서울,A2,120", "부산,B1,90"),
              rows("지점,잔액", "서울,220", "부산,90")),
            // CTE — 집계가 CTE 안에 있고 바깥은 읽기만 한다
            c("g1_cte_read_only_outer", Verdict.GRAIN_MISMATCH,
              "WITH agg AS (SELECT 계정코드, 계좌번호, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호) SELECT 계정코드, 계좌번호, 금액 FROM agg ORDER BY 계정코드, 계좌번호",
              "WITH agg AS (SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드) SELECT 계정코드, 금액 FROM agg ORDER BY 계정코드",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // 파생 테이블 — 이름이 아니라 본문이 기반 행 집합의 정체다
            c("g2_derived_table", Verdict.GRAIN_MISMATCH,
              "SELECT 계정코드, 계좌번호, 금액 FROM (SELECT 계정코드, 계좌번호, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호) t ORDER BY 1, 2",
              "SELECT 계정코드, 금액 FROM (SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드) t ORDER BY 1",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // CTE ✓ — 이름이 달라도(a/b) 본문이 같으면 같은 기반 행 집합이다
            c("i4_cte_different_name_same_body", Verdict.GRAIN_MISMATCH,
              "WITH a AS (SELECT 계정코드, 계좌번호, 금액 FROM 전표 WHERE 연도 = 2025) SELECT 계정코드, 계좌번호, SUM(금액) AS 금액 FROM a GROUP BY 계정코드, 계좌번호",
              "WITH b AS (SELECT 계정코드, 계좌번호, 금액 FROM 전표 WHERE 연도 = 2025) SELECT 계정코드, SUM(금액) AS 금액 FROM b GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,금액", "1010,150", "1020,70")),

            // — roll-up 거부
            // 제외 — HAVING. 집계 후 필터라 세밀한 쪽에 이미 행이 빠져 있을 수 있다
            c("e1_having", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호 HAVING SUM(금액) > 30",
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // 제외 — JOIN 차이. 부풀려진 행을 다시 합하면 중복 계산이 통과한다
            c("e2_join_fanout", Verdict.UNDECIDABLE,
              "SELECT l.계정코드, l.계좌번호, SUM(l.금액) AS 금액 FROM 전표 l JOIN 계좌 a ON a.계좌번호 = l.계좌번호 WHERE l.연도 = 2025 GROUP BY l.계정코드, l.계좌번호",
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // 제외 — 윈도우 함수. 행별 결과라 다시 합할 대상이 아니다
            c("e3_window", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, SUM(금액) OVER (PARTITION BY 계정코드) AS 금액 FROM 전표 WHERE 연도 = 2025",
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액", "1010,A1,150", "1010,A2,150", "1020,B1,70"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // 제외 — SELECT DISTINCT. 중복이 이미 지워져 원래 행 수를 모른다
            c("e4_select_distinct", Verdict.UNDECIDABLE,
              "SELECT DISTINCT 계정코드, 계좌번호 FROM 전표 WHERE 연도 = 2025",
              "SELECT 계정코드, COUNT(*) AS 건수 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호", "1010,A1", "1010,A2", "1020,B1"),
              rows("계정코드,건수", "1010,2", "1020,1")),
            // 제외 — COUNT(DISTINCT). 부분 결과를 더해도 전체가 안 나온다
            c("e5_count_distinct", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, COUNT(DISTINCT 거래처) AS 거래처수 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, COUNT(DISTINCT 거래처) AS 거래처수 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,거래처수", "1010,A1,2", "1010,A2,3", "1020,B1,4"),
              rows("계정코드,거래처수", "1010,4", "1020,4")),
            // 제외 — 투영에 스칼라 서브쿼리가 있다
            c("i9_scalar_subquery_in_projection", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, SUM(금액) AS 금액, (SELECT MAX(한도) FROM 계좌 a WHERE a.계좌번호 = 전표.계좌번호) AS 한도 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액,한도", "1010,A1,100,500", "1010,A2,50,500", "1020,B1,70,300"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // 제외 — SELECT * 가 pass-through 가 아닌 자리에 있다
            c("i10_select_star", Verdict.UNDECIDABLE,
              "SELECT * FROM 전표 WHERE 연도 = 2025",
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // CTE — 집계된 CTE 위에 다시 조건을 건다. 여전히 Undecidable
            c("g3_cte_post_aggregate_filter", Verdict.UNDECIDABLE,
              "WITH agg AS (SELECT 계정코드, 계좌번호, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호) SELECT 계정코드, 계좌번호, 금액 FROM agg WHERE 금액 > 30",
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // CTE ✗ — 이름은 같은데(src) 본문이 다르다. 다른 기반 행 집합이다
            c("i3_cte_same_name_different_body", Verdict.UNDECIDABLE,
              "WITH src AS (SELECT 계정코드, 계좌번호, 금액 FROM 전표 WHERE 연도 = 2025) SELECT 계정코드, 계좌번호, SUM(금액) AS 금액 FROM src GROUP BY 계정코드, 계좌번호",
              "WITH src AS (SELECT 계정코드, 금액 FROM 전표 WHERE 연도 = 2024) SELECT 계정코드, SUM(금액) AS 금액 FROM src GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // 기반 행 집합 ✗ — JOIN 은 같고 WHERE 가 다르다
            c("i8_where_differs", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2024 GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // 굵기 방향 ✗ — 키가 겹치지만(계정코드) 어느 쪽도 부분집합이 아니다
            c("i6_keys_overlap_not_subset", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, 부서, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 부서",
              rows("계정코드,계좌번호,금액", "1010,A1,100", "1010,A2,50", "1020,B1,70"),
              rows("계정코드,부서,금액", "1010,영업,150", "1020,영업,70")),
            // 집계 단위 — 잔액을 시간 축을 빼고 roll-up 했다. 숫자는 맞아떨어지지만 의미가 없다
            c("b3_semi_additive", Verdict.UNDECIDABLE,
              "SELECT 계좌, 월, SUM(잔액) AS 잔액 FROM 잔고 GROUP BY 계좌, 월",
              "SELECT 계좌, SUM(잔액) AS 잔액 FROM 잔고 GROUP BY 계좌",
              rows("계좌,월,잔액", "A,2024-01,100", "A,2024-02,120", "A,2024-03,90", "B,2024-01,10", "B,2024-02,20", "B,2024-03,30"),
              rows("계좌,잔액", "A,310", "B,60")),
            // 반가산 ✗ — roll-up 에서 빠지는 키 이름에 시간 힌트가 없고 컬럼 타입이 DATE 라서 걸린다
            c("i13_time_axis_by_column_type", Verdict.UNDECIDABLE,
              "SELECT 계좌, 기준, SUM(잔액) AS 잔액 FROM 잔고 GROUP BY 계좌, 기준",
              "SELECT 계좌, SUM(잔액) AS 잔액 FROM 잔고 GROUP BY 계좌",
              rows("계좌,기준,잔액", "A,2024-01-31,100", "A,2024-02-29,120", "B,2024-01-31,10", "B,2024-02-29,20"),
              rows("계좌,잔액", "A,220", "B,30")),
            // 가산성 — 비가산 값(이익률)은 어느 축으로도 못 합한다
            c("d1_non_additive", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, SUM(이익률) AS 이익률 FROM 지표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, SUM(이익률) AS 이익률 FROM 지표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,이익률", "1010,A1,0.2", "1010,A2,0.3", "1020,B1,0.4"),
              rows("계정코드,이익률", "1010,0.5", "1020,0.4")),
            // 가산성 — 미선언(기본값). 저작 전에는 모든 SUM 이 여기로 온다
            c("d2_undeclared", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, SUM(물량) AS 물량 FROM 재고 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, SUM(물량) AS 물량 FROM 재고 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,물량", "1010,A1,7", "1010,A2,3", "1020,B1,5"),
              rows("계정코드,물량", "1010,10", "1020,5")),
            // AVG ✗ — 세밀한 쪽이 집계인데 SUM·COUNT 를 안 싣고 있다
            c("i5_avg_without_sum_count", Verdict.UNDECIDABLE,
              "SELECT 지점, 월, AVG(금액) AS 평균 FROM 전표 WHERE 연도 = 2025 GROUP BY 지점, 월",
              "SELECT 지점, AVG(금액) AS 평균 FROM 전표 WHERE 연도 = 2025 GROUP BY 지점",
              rows("지점,월,평균", "서울,1,100", "서울,2,250", "부산,1,100"),
              rows("지점,평균", "서울,160", "부산,100")),
            // 비율 ✗ — 분모 SUM 이 세밀한 쪽 결과에 실리지 않았다
            c("i1_ratio_without_denominator", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, SUM(이익금액) AS 이익 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, SUM(이익금액) / SUM(매출금액) AS 이익률 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,이익", "1010,A1,30", "1010,A2,20", "1020,B1,25"),
              rows("계정코드,이익률", "1010,0.25", "1020,0.5")),
            // roll-up 원천 ✗ — 굵은 쪽이 SUM(금액) 인데 세밀한 쪽은 SUM(수수료) 만 싣는다
            c("j5_same_sum_missing_in_fine", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, SUM(수수료) AS 수수료 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,수수료", "1010,A1,3", "1010,A2,2", "1020,B1,7"),
              rows("계정코드,금액", "1010,150", "1020,70")),
            // 집계 인자가 식 ✗ — SUM(금액 * 환율). 환산 규칙이 들어간 형태
            c("j1_sum_arg_is_expression", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, SUM(금액 * 환율) AS 원화금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, SUM(금액 * 환율) AS 원화금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,원화금액", "1010,A1,130000", "1010,A2,65000", "1020,B1,91000"),
              rows("계정코드,원화금액", "1010,195000", "1020,91000")),
            // 집계 인자가 식 ✗ — COUNT(금액 * 환율), 세밀한 쪽은 원시 행
            c("j2_count_arg_is_expression", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, 금액, 환율 FROM 전표 WHERE 연도 = 2025",
              "SELECT 계정코드, COUNT(금액 * 환율) AS 건수 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,금액,환율", "1010,A1,100,1300", "1010,A2,50,1300", "1020,B1,70,1300"),
              rows("계정코드,건수", "1010,2", "1020,1")),
            // 집계 인자가 식 ✗ — MAX(금액 * 환율)
            c("j3_minmax_arg_is_expression", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, MAX(금액 * 환율) AS 최대 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, MAX(금액 * 환율) AS 최대 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,최대", "1010,A1,130000", "1010,A2,65000", "1020,B1,91000"),
              rows("계정코드,최대", "1010,130000", "1020,91000")),
            // 집계 인자가 식 ✗ — 비율의 분자가 SUM(컬럼) 이 아니라 SUM(식)
            c("j4_ratio_operand_not_column_sum", Verdict.UNDECIDABLE,
              "SELECT 계정코드, 계좌번호, SUM(이익금액 * 환율) AS 이익, SUM(매출금액) AS 매출 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드, 계좌번호",
              "SELECT 계정코드, SUM(이익금액 * 환율) / SUM(매출금액) AS 이익률 FROM 전표 WHERE 연도 = 2025 GROUP BY 계정코드",
              rows("계정코드,계좌번호,이익,매출", "1010,A1,39000,100", "1010,A2,26000,100", "1020,B1,32500,50"),
              rows("계정코드,이익률", "1010,325", "1020,650")),

            // — 선언되지 않은 행
            // 행 포함 범위 ✗ — 합계처럼 보이는 지역코드('ALL')지만 SQL 은 합계행을 선언하지 않았다
            c("a7_total_label_not_declared", Verdict.FAIL,
              "SELECT 지역, SUM(금액) AS 금액 FROM 전표 GROUP BY 지역",
              "SELECT 지역, SUM(금액) AS 금액 FROM 전표 WHERE 지역 <> 'ALL' GROUP BY 지역",
              rows("지역,금액", "서울,100", "부산,50", "ALL,70"),
              rows("지역,금액", "서울,100", "부산,50")),
            // 행 포함 범위 — 합계 라벨 없이 0값행만 한쪽에 있다
            c("i12_zero_rows_only", Verdict.FAIL,
              "SELECT 부서, SUM(금액) AS 금액 FROM 전표 GROUP BY 부서",
              "SELECT 부서, SUM(금액) AS 금액 FROM 전표 WHERE 금액 > 0 GROUP BY 부서",
              rows("부서,금액", "영업,100", "관리,50", "기타,0"),
              rows("부서,금액", "영업,100", "관리,50")),
            // 행 수는 다르지만 roll-up 이 아니다 — pred 가 WHERE 로 걸러냈다
            c("b4_different_filter", Verdict.FAIL,
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 GROUP BY 계정코드",
              "SELECT 계정코드, SUM(금액) AS 금액 FROM 전표 WHERE 금액 >= 50 GROUP BY 계정코드",
              rows("계정코드,금액", "1010,150", "1020,70", "1030,20"),
              rows("계정코드,금액", "1010,150", "1020,70")),

            // — 조회 범위
            // 조회 범위 — pred 가 직전 달을 기준점으로 더 읽었다. 1–6월 잔액은 같다
            c("r1_range_wider_month", Verdict.RANGE_WIDER,
              "SELECT 기준월, 잔액 FROM 잔고 WHERE 계좌 = 'A' AND 기준월 BETWEEN '2024-01' AND '2024-06'",
              "SELECT 기준월, 잔액 FROM 잔고 WHERE 계좌 = 'A' AND 기준월 BETWEEN '2023-12' AND '2024-06'",
              rows("기준월,잔액", "2024-01,100", "2024-02,120", "2024-03,90", "2024-04,95", "2024-05,110", "2024-06,130"),
              rows("기준월,잔액", "2023-12,80", "2024-01,100", "2024-02,120", "2024-03,90", "2024-04,95", "2024-05,110", "2024-06,130")),
            // 조회 범위 — 범위가 gold 는 CTE 안에, pred 는 본문에 있고 나머지 모양도 다르다. 묶음 단위는 같다
            c("r2_range_in_cte_vs_flat", Verdict.RANGE_WIDER,
              "WITH f AS (SELECT 회사, 연도, 유동자산, 유동부채 FROM 재무 WHERE 회사 IN ('롯데케미칼', 'LG디스플레이') AND 연도 BETWEEN 2021 AND 2025) SELECT 회사, 연도, SUM(유동자산) * 100 / SUM(유동부채) AS 유동비율 FROM f GROUP BY 회사, 연도",
              "SELECT r.회사, r.연도, SUM(r.유동자산) * 100 / SUM(r.유동부채) AS 유동비율 FROM 재무 r WHERE r.연도 >= 2020 AND r.연도 <= 2025 AND r.회사 IN ('롯데케미칼', 'LG디스플레이') GROUP BY r.회사, r.연도",
              rows("회사,연도,유동비율", "롯데케미칼,2021,206", "롯데케미칼,2022,150", "LG디스플레이,2021,94", "LG디스플레이,2022,80"),
              rows("회사,연도,유동비율", "롯데케미칼,2020,230", "롯데케미칼,2021,206", "롯데케미칼,2022,150", "LG디스플레이,2020,101", "LG디스플레이,2021,94", "LG디스플레이,2022,80")),
            // 조회 범위 — 2026-10-07 데모_금융 run 35 케이스 28 의 gold 그대로. 범위가 CTE 두 곳에 같은 값으로 걸렸고
            // pred 는 CTE 없이 한 블록이다. 2020 은 적자 직전의 기준점이고, 2021–2025 의 유동비율은 같다
            c("r2b_observed_gold_with_ctes", Verdict.RANGE_WIDER,
              "WITH f AS (SELECT crno, biz_year, enp_sale_amt, enp_bzop_pft, enp_crtm_npf, enp_tast_amt, enp_tdbt_amt, enp_tcpt_amt, fncl_debt_rto, ROW_NUMBER() OVER (PARTITION BY crno, biz_year ORDER BY pri, bas_dt DESC, id DESC) AS rn FROM (SELECT crno, biz_year, enp_sale_amt, enp_bzop_pft, enp_crtm_npf, enp_tast_amt, enp_tdbt_amt, enp_tcpt_amt, fncl_debt_rto, bas_dt, id, CASE WHEN fncl_dcd_nm = '연결요약재무제표' THEN 0 ELSE 1 END AS pri FROM summ_fina_stat WHERE crno IN ('1101110193196', '1101110393134') AND biz_year BETWEEN 2021 AND 2025) x), b AS (SELECT crno, biz_year, acit_nm, crtm_acit_amt, ROW_NUMBER() OVER (PARTITION BY crno, biz_year, acit_nm ORDER BY pri, bas_dt DESC, id DESC) AS rn FROM (SELECT crno, biz_year, crtm_acit_amt, bas_dt, id, CASE WHEN acit_nm = '이익잉여금(결손금)' THEN '이익잉여금' ELSE acit_nm END AS acit_nm, CASE WHEN fncl_dcd_nm = '연결재무제표 [member]' THEN 0 ELSE 1 END AS pri FROM bs WHERE crno IN ('1101110193196', '1101110393134') AND biz_year BETWEEN 2021 AND 2025 AND acit_nm IN ('유동자산', '유동부채')) x), n AS (SELECT crno, MIN(corp_nm) AS corp_nm FROM corp_outline WHERE crno IN ('1101110193196', '1101110393134') GROUP BY crno) SELECT n.corp_nm, f.biz_year, f.enp_bzop_pft AS op_profit, CAST(MAX(CASE WHEN b.acit_nm = '유동자산' THEN b.crtm_acit_amt END) AS DOUBLE) * 100 / NULLIF(MAX(CASE WHEN b.acit_nm = '유동부채' THEN b.crtm_acit_amt END), 0) AS current_ratio FROM f JOIN n ON n.crno = f.crno LEFT JOIN b ON b.crno = f.crno AND b.biz_year = f.biz_year AND b.rn = 1 WHERE f.rn = 1 GROUP BY n.corp_nm, f.biz_year, f.enp_bzop_pft ORDER BY n.corp_nm, f.biz_year",
              "SELECT c.corp_nm, s.biz_year, s.enp_bzop_pft AS op_profit, MAX(CASE WHEN b.acit_nm = '유동자산' THEN b.crtm_acit_amt END) * 100.0 / MAX(CASE WHEN b.acit_nm = '유동부채' THEN b.crtm_acit_amt END) AS current_ratio FROM summ_fina_stat s JOIN corp_outline c ON c.crno = s.crno JOIN bs b ON b.crno = s.crno AND b.biz_year = s.biz_year WHERE s.crno IN ('1101110193196', '1101110393134') AND s.biz_year BETWEEN 2020 AND 2025 AND b.acit_nm IN ('유동자산', '유동부채') GROUP BY c.corp_nm, s.biz_year, s.enp_bzop_pft",
              rows("corp_nm,biz_year,op_profit,current_ratio", "롯데케미칼,2021,1536,206", "롯데케미칼,2022,-762,150", "LG디스플레이,2021,2231,94", "LG디스플레이,2022,-2085,80"),
              rows("corp_nm,biz_year,op_profit,current_ratio", "롯데케미칼,2020,362,230", "롯데케미칼,2021,1536,206", "롯데케미칼,2022,-762,150", "LG디스플레이,2020,-291,101", "LG디스플레이,2021,2231,94", "LG디스플레이,2022,-2085,80")),
            // 조회 범위 — 끝을 열어 둔 pred, 연도 목록으로 쓴 gold
            c("r3_open_end_contains_list", Verdict.RANGE_WIDER,
              "SELECT 연도, 총소득 FROM 통계 WHERE 연도 IN (2022, 2023)",
              "SELECT 연도, 총소득 FROM 통계 WHERE 연도 >= 2021",
              rows("연도,총소득", "2022,500", "2023,520"),
              rows("연도,총소득", "2021,480", "2022,500", "2023,520")),
            // 조회 범위 — 잘라도 값이 다르다. 범위가 넓은 것은 이유가 아니다
            c("r4_range_wider_values_differ", Verdict.FAIL,
              "SELECT 기준월, 잔액 FROM 잔고 WHERE 기준월 BETWEEN '2024-01' AND '2024-02'",
              "SELECT 기준월, 잔액 FROM 잔고 WHERE 기준월 BETWEEN '2023-12' AND '2024-02'",
              rows("기준월,잔액", "2024-01,100", "2024-02,120"),
              rows("기준월,잔액", "2023-12,80", "2024-01,100", "2024-02,999")),
            // 조회 범위 — 넓히면서 조건 하나도 빠졌다(출금만 → 입출금 전부). 잘라도 범위 안에 행이 남는다
            c("r5_range_wider_and_filter_dropped", Verdict.FAIL,
              "SELECT 일자, 금액 FROM 전표 WHERE 구분 = '출금' AND 일자 BETWEEN '2024-01-01' AND '2024-01-31'",
              "SELECT 일자, 금액 FROM 전표 WHERE 일자 BETWEEN '2023-12-01' AND '2024-01-31'",
              rows("일자,금액", "2024-01-05,30", "2024-01-20,50"),
              rows("일자,금액", "2023-12-10,40", "2024-01-05,30", "2024-01-12,70", "2024-01-20,50")),
            // 조회 범위 — 개수 제한이 걸렸다. 범위 밖 행이 범위 안 행을 밀어내므로 잘라 맞춰도 같은 질문의 답이 아니다
            c("r6_row_limit_is_not_a_range", Verdict.FAIL,
              "SELECT 일자, 금액 FROM 전표 WHERE 일자 BETWEEN '2024-01-01' AND '2024-06-30' ORDER BY 금액 DESC LIMIT 3",
              "SELECT 일자, 금액 FROM 전표 WHERE 일자 BETWEEN '2023-12-01' AND '2024-06-30' ORDER BY 금액 DESC LIMIT 5",
              rows("일자,금액", "2024-03-02,900", "2024-05-11,800", "2024-01-20,700"),
              rows("일자,금액", "2023-12-24,950", "2024-03-02,900", "2023-12-31,850", "2024-05-11,800", "2024-01-20,700")),
            // 조회 범위 — 개수 제한을 ROWNUM 으로 걸었다. LIMIT 과 같은 제한이다
            c("r6b_rownum_is_a_row_limit", Verdict.FAIL,
              "SELECT 일자, 금액 FROM (SELECT 일자, 금액 FROM 전표 WHERE 일자 BETWEEN '2024-01-01' AND '2024-06-30' ORDER BY 금액 DESC) WHERE ROWNUM <= 3",
              "SELECT 일자, 금액 FROM (SELECT 일자, 금액 FROM 전표 WHERE 일자 BETWEEN '2023-12-01' AND '2024-06-30' ORDER BY 금액 DESC) WHERE ROWNUM <= 5",
              rows("일자,금액", "2024-03-02,900", "2024-05-11,800", "2024-01-20,700"),
              rows("일자,금액", "2023-12-24,950", "2024-03-02,900", "2023-12-31,850", "2024-05-11,800", "2024-01-20,700")),
            // 조회 범위 — 범위 컬럼이 결과에 없어 자를 수 없다(기간 합계). 12월에만 거래한 계좌가 더 나왔다
            c("r7_range_column_not_in_result", Verdict.FAIL,
              "SELECT 계좌, SUM(금액) AS 금액 FROM 전표 WHERE 일자 BETWEEN '2024-01-01' AND '2024-06-30' GROUP BY 계좌",
              "SELECT 계좌, SUM(금액) AS 금액 FROM 전표 WHERE 일자 BETWEEN '2023-12-01' AND '2024-06-30' GROUP BY 계좌",
              rows("계좌,금액", "A,100", "B,200"),
              rows("계좌,금액", "A,130", "B,200", "C,40")));
    }

    private static final Pattern ISO_DATE = Pattern.compile("^\\d{4}-\\d{2}-\\d{2}$");
    private static final Pattern NUMBER = Pattern.compile("^-?\\d+(\\.\\d+)?$");

    /** 헤더 + 행. 타입은 값에서 읽는다 — ISO 날짜는 DATE, 숫자는 DECIMAL, 나머지는 VARCHAR. */
    static SqlResult read(List<String> lines) {
        String[] names = lines.get(0).split(",", -1);
        List<String[]> raw = new ArrayList<>();
        for (int i = 1; i < lines.size(); i++) raw.add(lines.get(i).split(",", -1));
        List<ColumnHeader> columns = new ArrayList<>();
        for (int col = 0; col < names.length; col++) {
            boolean allNumber = !raw.isEmpty();
            boolean allDate = !raw.isEmpty();
            for (String[] row : raw) {
                String v = col < row.length ? row[col].trim() : "";
                if (v.isEmpty()) continue;
                if (!NUMBER.matcher(v).matches()) allNumber = false;
                if (!ISO_DATE.matcher(v).matches()) allDate = false;
            }
            ColumnType type = allDate ? ColumnType.DATE : allNumber ? ColumnType.DECIMAL : ColumnType.VARCHAR;
            columns.add(new ColumnHeader(names[col].trim(), type, null, null));
        }
        List<Object[]> out = new ArrayList<>();
        for (String[] row : raw) {
            Object[] cells = new Object[names.length];
            for (int col = 0; col < names.length; col++) {
                String v = col < row.length ? row[col].trim() : "";
                if (v.isEmpty()) cells[col] = null;
                else if (columns.get(col).type() == ColumnType.DECIMAL) cells[col] = new BigDecimal(v);
                else cells[col] = v;
            }
            out.add(cells);
        }
        return new SqlResult(columns, out);
    }
}
