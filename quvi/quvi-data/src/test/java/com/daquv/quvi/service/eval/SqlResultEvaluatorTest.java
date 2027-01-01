package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 결과집합 동치 판정의 invariant 묶음을 executable 로 잠금:
 *          (1) **빈 결과 → FAIL** (gold empty 를 PASS 로 인정하면 잘못 작성된 gold SQL 의
 *              0건 반환을 false-pass 로 흘려보냄 — null/empty 둘 다 명시적 FAIL),
 *          (2) **row count 불일치 → FAIL** (gold/pred 행 수 다르면 다른 데이터),
 *          (3) **컬럼 벡터 비교** — gold 의 컬럼명과 pred 의 컬럼명이 달라도 *컬럼 데이터
 *              vector* 가 매칭되면 PASS. SQL alias / 추가 컬럼은 NL2SQL 자유 영역,
 *          (4) **계산한 열의 tolerance default 0.01** — 소수점 미세 차이 false-fail 방지(저장된 컬럼을 읽는
 *              열의 기본 0 은 gold SQL 이 필요해 ToleranceByColumnKindTest). 호출자가 0 명시 시 strict 비교 가능,
 *          (5) **conditionCols / ignoreRowOrder / ignoreColumnOrder / allowExtraColumn**
 *              EvalOptions 의 모든 차원 적용 contract (evaluate contract),
 *          (6) **순수 함수** — DB / pipeline 상태 영향 없음 (부작용 없음, idempotent).
 *          (7) **매칭 실패 진단** — 컬럼 이름만으로는 무엇이 틀렸는지 알 수 없어 운영자가 agent
 *              수정을 헛돌렸다(2026-09 문의). 실패 컬럼마다 누락 / 컬럼 순서 / 행 순서 / 값 다름(빈 값
 *              NULL↔''·공백·대소문자·숫자·그 외 건수 + 예시)을 detail 에, 데이터 불일치 컬럼은 reason
 *              에도 싣는다. 판정 자체는 바꾸지 않는다.
 *          본 evaluator 의 정합성이 eval PASS/FAIL 판정의 기준 — 회귀 시 운영자가 회귀
 *          판단 자체를 신뢰 못 함.
 *          (CLAUDE.md `Testing > Test purpose`. gold/pred 는 {@link SqlResult} —
 *          컬럼은 <b>명시 순서 헤더</b>, 행은 positional {@code Object[]} 다. evaluate 가 헤더 인덱스로
 *          컬럼 벡터를 뽑으므로 ⛔ 순서를 Map iteration 에 맡기면 안 된다.)
 *
 * Rule: SE-C1, SE-I2, SE-I3, SE-I4
 */
public class SqlResultEvaluatorTest {

    private SqlResultEvaluator evaluator;

    @BeforeEach
    public void setUp() {
        evaluator = new SqlResultEvaluator();
    }

    /** 명시 순서 헤더 (타입은 값 비교에 무관 — VARCHAR 로 통일). */
    private static List<ColumnHeader> cols(String... names) {
        List<ColumnHeader> list = new ArrayList<>(names.length);
        for (String n : names) {
            list.add(new ColumnHeader(n, ColumnType.VARCHAR));
        }
        return list;
    }

    /** 헤더 + positional 행으로 캐리어 구성. */
    private static SqlResult result(List<ColumnHeader> cols, Object[]... rows) {
        return new SqlResult(cols, new ArrayList<>(Arrays.asList(rows)));
    }

    // ── Null / Empty ──

    @Test
    public void testEvaluate_BothNull_Fail() {
        SqlEvalResult result = evaluator.evaluate(null, null, EvalOptions.builder().build());
        assertThat(result.isPass()).isFalse();
        assertThat(result.getReason()).contains("비어있습니다");
    }

    @Test
    public void testEvaluate_BothEmpty_Fail() {
        SqlEvalResult result = evaluator.evaluate(
                SqlResult.empty(List.of()), SqlResult.empty(List.of()), EvalOptions.builder().build());
        assertThat(result.isPass()).isFalse();
        assertThat(result.getReason()).contains("비어있습니다");
    }

    @Test
    public void testEvaluate_GoldEmptyPredNot_FailsAsEmptyNotRowCount() {
        SqlEvalResult result = evaluator.evaluate(
                SqlResult.empty(List.of()), result(cols("col1"), new Object[]{"a"}), EvalOptions.builder().build());
        assertThat(result.isPass()).isFalse();
        assertThat(result.getCategory()).isEqualTo(SqlEvalResult.Category.BOTH_EMPTY);
        assertThat(result.getReason()).contains("비어있습니다");
    }

    // ── Row count mismatch ──

    @Test
    public void testEvaluate_DifferentRowCount_Fail() {
        SqlResult gold = result(cols("col1"), new Object[]{"a"}, new Object[]{"b"});
        SqlResult pred = result(cols("col1"), new Object[]{"a"});

        SqlEvalResult result = evaluator.evaluate(gold, pred, EvalOptions.builder().build());

        assertThat(result.isPass()).isFalse();
        assertThat(result.getReason()).contains("행 수 불일치");
    }

    /** Purpose: refactor-safety — gold>pred 방향이면 "과포함/누락" 계열 힌트를 단다. */
    @Test
    public void testEvaluate_RowCount_GoldGreater_OverInclusionHint() {
        SqlResult gold = result(cols("c"), new Object[]{"a"}, new Object[]{"b"});
        SqlResult pred = result(cols("c"), new Object[]{"a"});

        SqlEvalResult result = evaluator.evaluate(gold, pred, EvalOptions.builder().build());

        assertThat(result.getReason()).contains("WHERE 과포함");
        assertThat(result.getReason()).contains("GROUP BY 누락");
    }

    /** Purpose: refactor-safety — gold<pred 방향이면 "미포함/과포함" 계열 힌트를 단다. */
    @Test
    public void testEvaluate_RowCount_GoldSmaller_UnderInclusionHint() {
        SqlResult gold = result(cols("c"), new Object[]{"a"});
        SqlResult pred = result(cols("c"), new Object[]{"a"}, new Object[]{"b"});

        SqlEvalResult result = evaluator.evaluate(gold, pred, EvalOptions.builder().build());

        assertThat(result.getReason()).contains("WHERE 미포함");
        assertThat(result.getReason()).contains("GROUP BY 과포함");
    }

    // ── Exact match ──

    @Test
    public void testEvaluate_ExactMatch_Pass() {
        SqlResult gold = result(cols("name", "age"),
                new Object[]{"Alice", 30}, new Object[]{"Bob", 25});
        SqlResult pred = result(cols("name", "age"),
                new Object[]{"Alice", 30}, new Object[]{"Bob", 25});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(false).tolerance(0.0).build());

        assertThat(result.isPass()).isTrue();
        assertThat(result.getColumnMatches()).isNotEmpty();
    }

    // ── Column vector matching (different column names) ──

    @Test
    public void testEvaluate_DifferentColumnNames_VectorMatch() {
        SqlResult gold = result(cols("revenue"), new Object[]{100}, new Object[]{200});
        SqlResult pred = result(cols("total_revenue"), new Object[]{100}, new Object[]{200});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(false).tolerance(0.0).build());

        assertThat(result.isPass()).isTrue();
    }

    // ── Numeric tolerance ──

    /** tolerance 0 은 같은 값이다 — double 이 지키지 못하는 큰 ID·넓은 DECIMAL 도 서로 다르면 다르다. */
    @Test
    public void testEvaluate_ZeroTolerance_DistinguishesIdsBeyondDoublePrecision() {
        for (Object[] pair : new Object[][]{
                {9007199254740993L, 9007199254740992L},
                {new BigDecimal("12345678901234567.01"), new BigDecimal("12345678901234567.02")}}) {
            SqlResult gold = result(cols("id"), new Object[]{pair[0]});
            SqlResult pred = result(cols("id"), new Object[]{pair[1]});

            assertThat(evaluator.evaluate(gold, pred, EvalOptions.builder().tolerance(0.0).build()).isPass())
                    .as("%s vs %s", pair[0], pair[1]).isFalse();
            assertThat(evaluator.evaluate(gold, gold, EvalOptions.builder().tolerance(0.0).build()).isPass())
                    .as("%s vs itself", pair[0]).isTrue();
        }
    }

    /** 같은 큰 값이 한쪽은 정수, 한쪽은 소수 타입으로 와도 같은 값이다. */
    @Test
    public void testEvaluate_SameWideValueAcrossNumericTypes_Pass() {
        SqlResult gold = result(cols("id"), new Object[]{9007199254740993L}, new Object[]{1L});
        SqlResult pred = result(cols("id"), new Object[]{new BigInteger("1")}, new Object[]{new BigDecimal("9007199254740993.00")});

        assertThat(evaluator.evaluate(gold, pred, EvalOptions.builder().tolerance(0.0).build()).isPass()).isTrue();
    }

    @Test
    public void testEvaluate_NumericTolerance_WithinRange_Pass() {
        SqlResult gold = result(cols("val"), new Object[]{100.0});
        SqlResult pred = result(cols("val"), new Object[]{100.05});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(false).tolerance(0.1).build());

        assertThat(result.isPass()).isTrue();
    }

    @Test
    public void testEvaluate_NumericTolerance_OutOfRange_Fail() {
        SqlResult gold = result(cols("val"), new Object[]{100.0});
        SqlResult pred = result(cols("val"), new Object[]{200.0});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(false).tolerance(0.1).build());

        assertThat(result.isPass()).isFalse();
    }

    // ── Ignore row order ──

    @Test
    public void testEvaluate_IgnoreRowOrder_Pass() {
        SqlResult gold = result(cols("name"), new Object[]{"Alice"}, new Object[]{"Bob"});
        SqlResult pred = result(cols("name"), new Object[]{"Bob"}, new Object[]{"Alice"});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(true).tolerance(0.0).build());

        assertThat(result.isPass()).isTrue();
    }

    @Test
    public void testEvaluate_RowOrderDependent_Fail() {
        SqlResult gold = result(cols("name"), new Object[]{"Alice"}, new Object[]{"Bob"});
        SqlResult pred = result(cols("name"), new Object[]{"Bob"}, new Object[]{"Alice"});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(false).tolerance(0.0).build());

        assertThat(result.isPass()).isFalse();
    }

    // ── Condition columns ──

    @Test
    public void testEvaluate_ConditionCols_OnlyChecksSpecified() {
        SqlResult gold = result(cols("name", "age"), new Object[]{"Alice", 30});
        SqlResult pred = result(cols("name", "age"), new Object[]{"Alice", 99});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().conditionCols(List.of(0)).ignoreRowOrder(false).tolerance(0.0).build());

        assertThat(result.isPass()).isTrue();
    }

    @Test
    public void testEvaluate_ConditionCols_AllOutsideGoldWidth_FailsInsteadOfComparingNothing() {
        SqlResult gold = result(cols("name", "age"), new Object[]{"Alice", 30});
        SqlResult pred = result(cols("name", "age"), new Object[]{"Bob", 99});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().conditionCols(List.of(5)).ignoreRowOrder(false).tolerance(0.0).build());

        assertThat(result.isPass()).isFalse();
        assertThat(result.getCategory()).isEqualTo(SqlEvalResult.Category.COLUMN_MATCH);
        assertThat(result.getReason()).contains("condition_cols");
    }

    // ── Null values ──

    @Test
    public void testEvaluate_NullValues_Match() {
        SqlResult gold = result(cols("name"), new Object[]{null});
        SqlResult pred = result(cols("name"), new Object[]{null});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(false).tolerance(0.0).build());

        assertThat(result.isPass()).isTrue();
    }

    // ── Column mismatch detail ──

    @Test
    public void testEvaluate_ColumnMismatch_ReportsUnmatched() {
        SqlResult gold = result(cols("col"), new Object[]{"a"});
        SqlResult pred = result(cols("col"), new Object[]{"b"});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(false).tolerance(0.0).build());

        assertThat(result.isPass()).isFalse();
        // 같은 이름 컬럼이 존재하므로 "누락"이 아니라 "데이터 불일치"로 분류된다.
        assertThat(result.getReason()).contains("칼럼 데이터 불일치");
        assertThat(result.getReason()).contains("col");
    }

    /**
     * Purpose: refactor-safety — pred 에 대응 컬럼 자체가 없으면(컬럼 수 부족) "칼럼 누락"으로 분류한다.
     * gold=[name, age], pred=[name] (name 값은 일치, age 컬럼 자체가 pred 에 없음).
     */
    @Test
    public void testEvaluate_ColumnMismatch_MissingColumn_ClassifiedAsMissing() {
        SqlResult gold = result(cols("name", "age"), new Object[]{"Alice", 30});
        SqlResult pred = result(cols("name"), new Object[]{"Alice"});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().allowExtraColumn(true).build());

        assertThat(result.isPass()).isFalse();
        assertThat(result.getReason()).contains("칼럼 누락");
        assertThat(result.getReason()).contains("age");
        assertThat(result.getReason()).doesNotContain("칼럼 데이터 불일치");
    }

    /**
     * Purpose: refactor-safety — alias 만 다르고(이름 불일치) 값이 다른 컬럼은, 잉여 pred 슬롯이
     * 남아 있으면 "누락"이 아니라 "데이터 불일치"로 분류된다 (하이브리드 규칙 2).
     * gold=[v], pred=[w]: 이름 다름, 값 다름, 잉여 pred 슬롯 1개 → 데이터 불일치.
     */
    @Test
    public void testEvaluate_ColumnMismatch_AliasDiffValueDiff_ClassifiedAsDataMismatch() {
        SqlResult gold = result(cols("gcol"), new Object[]{"a"});
        SqlResult pred = result(cols("pcol"), new Object[]{"b"});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().tolerance(0.0).build());

        assertThat(result.isPass()).isFalse();
        assertThat(result.getReason()).contains("칼럼 데이터 불일치");
        assertThat(result.getReason()).doesNotContain("칼럼 누락");
    }

    // ── (7) 매칭 실패 진단 ──

    private static EvalOptions lenient() {
        return EvalOptions.builder().ignoreRowOrder(true).ignoreColumnOrder(true)
                .allowExtraColumn(true).tolerance(0.0).build();
    }

    /** 같은 계좌인데 별명 한 행이 gold 는 빈 문자열, pred 는 NULL — 값 모음 자체가 다르다. */
    @Test
    public void diagnose_emptyVsNull_namesTheKindAndShowsBothValues() {
        SqlResult gold = result(cols("bank_nm", "acct_no_mask", "acct_nickname"),
                new Object[]{"국민은행", "****-0001", ""},
                new Object[]{"국민은행", "****-0002", "정기예금"},
                new Object[]{"국민은행", "****-0003", "적금"});
        SqlResult pred = result(cols("ACCT_KEY", "ACCT_NICKNAME", "ACCT_NO_MASK", "BANK_NM"),
                new Object[]{3, "적금", "****-0003", "국민은행"},
                new Object[]{1, null, "****-0001", "국민은행"},
                new Object[]{2, "정기예금", "****-0002", "국민은행"});

        SqlEvalResult result = evaluator.evaluate(gold, pred, lenient());

        assertThat(result.isPass()).isFalse();
        // 표기 차이는 WHERE 가 고칠 자리가 아니므로 WHERE 힌트를 달지 않는다.
        assertThat(result.getReason()).isEqualTo("칼럼 데이터 불일치: acct_nickname - 값 다름: pred ACCT_NICKNAME 과 "
                + "3행 중 1행 (빈 값 표현 차이(NULL/'') 1개); 예: gold='', pred=NULL");
        SqlEvalResult.ColumnMatch failed = result.getColumnMatches().get(2);
        assertThat(failed.getDetail()).startsWith("값 다름: pred ACCT_NICKNAME");
        assertThat(failed.getSampleMismatches()).singleElement()
                .satisfies(vm -> {
                    assertThat(vm.getGold()).isEqualTo("");
                    assertThat(vm.getPred()).isNull();
                });
    }

    /**
     * 2026-09 ihbq 문의 — 값 모음이 같은데(NULL 과 '' 이 섞인 별명 컬럼) pred 행 순서만 다르면 행 순서
     * 무시가 켜져 있어도 "값 다름: 3행 중 0행" 으로 FAIL 했다. 같은 값 모음은 행 순서와 무관하게 PASS 다.
     */
    @Test
    public void ignoreRowOrder_nullAndEmptyMixed_passesRegardlessOfRowOrder() {
        SqlResult gold = result(cols("acct_no", "acct_nickname"),
                new Object[]{"001", null},
                new Object[]{"002", ""},
                new Object[]{"003", "운영"});
        SqlResult pred = result(cols("ACCT_NO", "ACCT_NICKNAME"),
                new Object[]{"002", ""},
                new Object[]{"001", null},
                new Object[]{"003", "운영"});

        assertThat(evaluator.evaluate(gold, pred, lenient()).isPass()).isTrue();
    }

    /** 같은 값 모음을 행 순서 고정으로 비교하면 진단은 "값 다름" 이 아니라 "행 순서 다름" 이다. */
    @Test
    public void diagnose_rowOrder_nullAndEmptyMixed_whenOrderIsFixed() {
        SqlResult gold = result(cols("v"), new Object[]{null}, new Object[]{""}, new Object[]{"a"});
        SqlResult pred = result(cols("v"), new Object[]{""}, new Object[]{null}, new Object[]{"a"});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(false).tolerance(0.0).build());

        assertThat(result.getColumnMatches().get(0).getDetail())
                .isEqualTo("행 순서 다름: pred v 과 값은 같고 순서만 다름");
    }

    @Test
    public void diagnose_countsEachKindWithoutInflatingSortedShift() {
        // 행 순서 무시 — 정렬 후 자리 비교였다면 앞 값 하나가 달라도 뒤가 전부 밀려 5건이 된다
        SqlResult gold = result(cols("v"),
                new Object[]{"a  b"}, new Object[]{"Y"}, new Object[]{"k1"}, new Object[]{"m"}, new Object[]{"z"});
        SqlResult pred = result(cols("v"),
                new Object[]{"a b"}, new Object[]{"y"}, new Object[]{"k2"}, new Object[]{"m"}, new Object[]{"z"});

        SqlEvalResult result = evaluator.evaluate(gold, pred, lenient());

        assertThat(result.getColumnMatches().get(0).getDetail())
                .startsWith("값 다름: pred v 과 5행 중 3행 (공백 차이 1개, 대소문자 차이 1개, 값 자체가 다름 1개)");
        assertThat(result.getReason()).endsWith(" - WHERE 조건 또는 GROUP BY 조건 확인 필요");
    }

    @Test
    public void diagnose_numberOutsideTolerance() {
        SqlResult gold = result(cols("amt"), new Object[]{100}, new Object[]{200});
        SqlResult pred = result(cols("amt"), new Object[]{100.5}, new Object[]{200.001});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(true).tolerance(0.01).build());

        assertThat(result.getColumnMatches().get(0).getDetail())
                .isEqualTo("값 다름: pred amt 과 2행 중 1행 (숫자가 다른 칸 1개); 예: gold=100, pred=100.5");
    }

    /** 판정이 정확한 꼴로 읽는 15 자리 넘는 숫자도 진단에서 숫자다 — 숫자가 다른 칸으로 세고, 오차 안의 쌍은 지운다. */
    @Test
    public void diagnose_numbersBeyondDoublePrecisionAreNumbers() {
        SqlResult gold = result(cols("id"),
                new Object[]{new BigDecimal("12345678901234567.01")}, new Object[]{9007199254740993L});
        SqlResult pred = result(cols("id"),
                new Object[]{new BigDecimal("12345678901234567.02")}, new Object[]{1.5});

        for (boolean ignoreRowOrder : new boolean[]{false, true}) {
            SqlEvalResult strict = evaluator.evaluate(gold, pred,
                    EvalOptions.builder().ignoreRowOrder(ignoreRowOrder).tolerance(0.0).build());
            assertThat(strict.getColumnMatches().get(0).getDetail()).as("ignoreRowOrder=%s", ignoreRowOrder)
                    .startsWith("값 다름: pred id 과 2행 중 2행 (숫자가 다른 칸 2개); 예: gold=12345678901234567.01, ");
        }

        SqlEvalResult tolerant = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(true).tolerance(0.01).build());
        assertThat(tolerant.getColumnMatches().get(0).getDetail())
                .isEqualTo("값 다름: pred id 과 2행 중 1행 (숫자가 다른 칸 1개); 예: gold=9007199254740993, pred=1.5");
    }

    /** 누락으로 분류된 컬럼은 detail 도 누락을 말하고, 엉뚱한 짝과 비교한 값 샘플을 싣지 않는다. */
    @Test
    public void diagnose_missingColumn_detailAgreesWithReason() {
        SqlResult gold = result(cols("계정코드", "계좌번호", "금액"),
                new Object[]{"1010", "A1", 100}, new Object[]{"1020", "B1", 70});
        SqlResult pred = result(cols("계정코드", "금액"),
                new Object[]{"1010", 100}, new Object[]{"1020", 70});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreColumnOrder(false).ignoreRowOrder(false).tolerance(0.01).build());

        SqlEvalResult.ColumnMatch missing = result.getColumnMatches().get(1);
        assertThat(missing.getDetail()).isEqualTo("pred 가 싣지 않음 (같은 이름의 컬럼이 pred 에 없음)");
        assertThat(missing.getSampleMismatches()).isEmpty();
        // 밀려서 비교된 뒤 컬럼 — 값이 같은 컬럼을 다른 자리에서 찾은 것은 밀림을 확인해 주므로 남는다.
        assertThat(result.getColumnMatches().get(2).getDetail())
                .isEqualTo("컬럼 순서 다름: 값이 같은 컬럼이 pred 2번째(금액)에 있음");
    }

    @Test
    public void diagnose_columnOrder_whenOrderIsFixed() {
        SqlResult gold = result(cols("name", "age"), new Object[]{"Alice", 30});
        SqlResult pred = result(cols("age", "name"), new Object[]{30, "Alice"});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreColumnOrder(false).ignoreRowOrder(false).tolerance(0.0).build());

        assertThat(result.getColumnMatches().get(0).getDetail())
                .isEqualTo("컬럼 순서 다름: 값이 같은 컬럼이 pred 2번째(name)에 있음");
        assertThat(result.getReason()).doesNotContain("WHERE");
    }

    @Test
    public void diagnose_rowOrder_whenOrderIsFixed() {
        SqlResult gold = result(cols("v"), new Object[]{"a"}, new Object[]{"b"});
        SqlResult pred = result(cols("v"), new Object[]{"b"}, new Object[]{"a"});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreRowOrder(false).tolerance(0.0).build());

        assertThat(result.getColumnMatches().get(0).getDetail())
                .isEqualTo("행 순서 다름: pred v 과 값은 같고 순서만 다름");
    }

    // ── ignoreColumnOrder ──

    @Test
    public void testEvaluate_IgnoreColumnOrder_True_ColumnsReordered_Pass() {
        // Given: gold=[name, age], pred=[age, name] (values same but column order different)
        SqlResult gold = result(cols("name", "age"), new Object[]{"Alice", 30});
        SqlResult pred = result(cols("age", "name"), new Object[]{30, "Alice"});

        // When: ignoreColumnOrder=true (default) → greedy search finds match
        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreColumnOrder(true).ignoreRowOrder(false).tolerance(0.0).build());

        // Then
        assertThat(result.isPass()).isTrue();
    }

    @Test
    public void testEvaluate_IgnoreColumnOrder_False_SameOrder_Pass() {
        // Given: gold=[name, age], pred=[n, a] (same positional order)
        SqlResult gold = result(cols("name", "age"), new Object[]{"Alice", 30});
        SqlResult pred = result(cols("n", "a"), new Object[]{"Alice", 30});

        // When: ignoreColumnOrder=false → positional match
        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreColumnOrder(false).ignoreRowOrder(false).tolerance(0.0).build());

        // Then
        assertThat(result.isPass()).isTrue();
    }

    @Test
    public void testEvaluate_IgnoreColumnOrder_False_DifferentOrder_Fail() {
        // Given: gold=[name, age], pred=[age, name] (swapped order)
        SqlResult gold = result(cols("name", "age"), new Object[]{"Alice", 30});
        SqlResult pred = result(cols("age", "name"), new Object[]{30, "Alice"});

        // When: ignoreColumnOrder=false → positional mismatch
        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().ignoreColumnOrder(false).ignoreRowOrder(false).tolerance(0.0).build());

        // Then
        assertThat(result.isPass()).isFalse();
    }

    // ── allowExtraColumn ──

    @Test
    public void testEvaluate_AllowExtraColumn_True_ExtraPredCols_Pass() {
        // Given: gold has 1 column, pred has 2 columns
        SqlResult gold = result(cols("name"), new Object[]{"Alice"});
        SqlResult pred = result(cols("name", "extra"), new Object[]{"Alice", "ignored"});

        // When: allowExtraColumn=true (default)
        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().allowExtraColumn(true).ignoreRowOrder(false).tolerance(0.0).build());

        // Then
        assertThat(result.isPass()).isTrue();
    }

    @Test
    public void testEvaluate_AllowExtraColumn_False_ExtraPredCols_Fail() {
        // Given: gold has 1 column, pred has 2 columns
        SqlResult gold = result(cols("name"), new Object[]{"Alice"});
        SqlResult pred = result(cols("name", "extra"), new Object[]{"Alice", "should_fail"});

        // When: allowExtraColumn=false
        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().allowExtraColumn(false).ignoreRowOrder(false).tolerance(0.0).build());

        // Then
        assertThat(result.isPass()).isFalse();
        assertThat(result.getReason()).contains("pred 컬럼 수 초과")
                .contains("gold 열은 전부 맞고 pred 가 1열 더 실음");
    }

    @Test
    public void testEvaluate_AllowExtraColumn_False_ExtraPredCols_ReasonSaysGoldColumnsDiffer() {
        SqlResult gold = result(cols("name"), new Object[]{"Alice"});
        SqlResult pred = result(cols("name", "extra"), new Object[]{"Bob", "x"});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().allowExtraColumn(false).ignoreRowOrder(false).tolerance(0.0).build());

        assertThat(result.isPass()).isFalse();
        assertThat(result.getCategory()).isEqualTo(SqlEvalResult.Category.PRED_COLUMN_EXCESS);
        assertThat(result.getReason()).contains("gold 열도 맞지 않음");
    }

    @Test
    public void testEvaluate_AllowExtraColumn_False_SameColCount_Pass() {
        // Given: gold and pred have same number of columns
        SqlResult gold = result(cols("name"), new Object[]{"Alice"});
        SqlResult pred = result(cols("n"), new Object[]{"Alice"});

        // When: allowExtraColumn=false but no extra columns
        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().allowExtraColumn(false).ignoreRowOrder(false).tolerance(0.0).build());

        // Then
        assertThat(result.isPass()).isTrue();
    }

    // ── 1:1 짝 ──

    /** 1:1 짝이 하나라도 있으면 Pass 다 — 오차 안의 이웃 값을 먼저 집은 컬럼이 뒤 컬럼의 짝을 막지 않는다. */
    @Test
    public void testEvaluate_NeighbourWithinTolerance_DoesNotTakeTheOnlyPairOfALaterColumn() {
        SqlResult gold = result(cols("a", "b", "c"), new Object[]{0.10, 0.108, 0.116});
        SqlResult pred = result(cols("x", "y", "z"), new Object[]{0.108, 0.116, 0.10});

        SqlEvalResult result = evaluator.evaluate(gold, pred, EvalOptions.builder().build());

        assertThat(result.isPass()).isTrue();
        assertThat(result.getColumnMatches()).extracting(SqlEvalResult.ColumnMatch::getPredColumn)
                .doesNotHaveDuplicates().doesNotContainNull();
    }

    @Test
    public void testEvaluate_ComputedColumn_GivesBackThePairAPlainColumnNeeds() {
        SqlResult gold = result(cols("ratio", "rate"), new Object[]{0.105, 0.10});
        SqlResult pred = result(cols("x", "y"), new Object[]{0.10, 0.106});

        SqlEvalResult result = evaluator.evaluate(gold, pred,
                EvalOptions.builder().plainColumns(List.of("rate")).build());

        assertThat(result.isPass()).isTrue();
        assertThat(result.getColumnMatches()).extracting(SqlEvalResult.ColumnMatch::getPredColumn)
                .containsExactly("y", "x");
    }

    @Test
    public void testEvaluate_NoOneToOnePairing_Fails() {
        SqlResult gold = result(cols("a", "b", "c"), new Object[]{0.10, 0.108, 0.116});
        SqlResult pred = result(cols("x", "y", "z"), new Object[]{0.108, 0.116, 0.5});

        SqlEvalResult result = evaluator.evaluate(gold, pred, EvalOptions.builder().build());

        assertThat(result.isPass()).isFalse();
        assertThat(result.getCategory()).isEqualTo(SqlEvalResult.Category.COLUMN_MATCH);
    }
}
