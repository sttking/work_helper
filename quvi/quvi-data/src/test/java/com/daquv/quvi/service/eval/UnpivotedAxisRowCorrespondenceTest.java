package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 정규화가 만들어 낸 차원 축은 순서가 아니라 키다. {@code ignoreRowOrder} 는 "행 순서는
 *          답의 일부가 아니다" 라는 뜻이지 "어느 행의 값인지는 답의 일부가 아니다" 라는 뜻이 아니므로,
 *          펴서 만든 축을 가로질러 값이 뒤바뀐 결과는 통과하지 않는다. 행 순서만 다른 결과는 그대로 통과한다 —
 *          NULL 과 '', 숫자와 같은 글자의 문자열처럼 다른 값이 섞여도 같은 행 묶음 모음은 행 순서와 무관하게 같은 판정이다.
 *          incident (2026-09-17 관측): 월을 컬럼으로 편 gold 와 1월·2월 값을 뒤바꾼 pred 가 PASS 로 나왔다 —
 *          비교기가 컬럼 벡터를 각각 정렬해 맞춰 행 대응이 사라졌다. 저작된 condition_cols 는 편 gold 의 열로 옮겨 걸린다 —
 *          편 열을 지정했으면 펴서 생긴 차원·측정값 열이 그 자리를 잇는다.
 *          (CLAUDE.md `Testing > Test purpose` — invariant · incident)
 *
 * Rule: SE-C1, SE-I76
 */
class UnpivotedAxisRowCorrespondenceTest {

    private static final String GOLD_PIVOTED =
            "SELECT acct, "
                    + "SUM(CASE WHEN mm = '1' THEN amt END) AS \"1월\", "
                    + "SUM(CASE WHEN mm = '2' THEN amt END) AS \"2월\" "
                    + "FROM ledger GROUP BY acct";
    private static final String PRED_LONG =
            "SELECT acct, mm, SUM(amt) AS amt FROM ledger GROUP BY acct, mm";

    private static SqlResult result(List<String> names, List<ColumnType> types, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) cols.add(new ColumnHeader(names.get(i), types.get(i), null, null));
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }

    private static SqlResult goldWide() {
        return result(List.of("acct", "1월", "2월"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"매출", new BigDecimal("100"), new BigDecimal("120")},
                new Object[]{"비용", new BigDecimal("40"), new BigDecimal("50")});
    }

    private static SqlResult predLong(Object... amounts) {
        return result(List.of("acct", "mm", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"매출", "1", amounts[0]},
                new Object[]{"매출", "2", amounts[1]},
                new Object[]{"비용", "1", amounts[2]},
                new Object[]{"비용", "2", amounts[3]});
    }

    private static SqlEvalResult compare(SqlResult pred) {
        return ResultComparison.compare(GOLD_PIVOTED, PRED_LONG, "postgres", goldWide(), pred,
                EvalOptions.builder().build(), (t, c) -> java.util.Optional.empty());
    }

    /** condition_cols 는 저작된 gold 의 열 번호다 — 편 열(1월)을 지정했으면 편 뒤의 측정값도 대조에 든다. */
    @Test
    void conditionColsNamingAnUnpivotedColumn_stillCompareTheAmounts() {
        SqlEvalResult r = ResultComparison.compare(GOLD_PIVOTED, PRED_LONG, "postgres", goldWide(),
                predLong(new BigDecimal("999"), new BigDecimal("120"), new BigDecimal("40"), new BigDecimal("50")),
                EvalOptions.builder().conditionCols(List.of(0, 1)).build(), (t, c) -> java.util.Optional.empty());

        assertThat(r.isPass()).isFalse();
        assertThat(r.getNormalizations()).anyMatch(n -> n.startsWith("condition_cols moved onto the unpivoted gold"));
    }

    @Test
    void swappedAcrossUnpivotedAxis_fails() {
        SqlEvalResult r = compare(predLong(
                new BigDecimal("120"), new BigDecimal("100"),
                new BigDecimal("50"), new BigDecimal("40")));

        assertThat(r.isPass()).isFalse();
        assertThat(r.getCategory()).isEqualTo(SqlEvalResult.Category.ROW_MATCH);
        // 사유만으로 "어느 행의 어떤 값이 어긋났나" 가 읽혀야 한다 — 결과표를 따로 열지 않고 판단한다.
        assertThat(r.getReason())
                .contains("acct, mm, sum_amt")
                .contains("gold[매출, 1, 100] ≠ pred[매출, 1, 120]");
    }

    @Test
    void sameValuesOnSameAxis_passes() {
        SqlEvalResult r = compare(predLong(
                new BigDecimal("100"), new BigDecimal("120"),
                new BigDecimal("40"), new BigDecimal("50")));

        assertThat(r.isPass()).isTrue();
        assertThat(r.getNormalizations()).anyMatch(n -> n.contains("unpivoted"));
    }

    @Test
    void rowOrderAloneStillIgnored() {
        SqlResult shuffled = result(List.of("acct", "mm", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"비용", "2", new BigDecimal("50")},
                new Object[]{"매출", "1", new BigDecimal("100")},
                new Object[]{"비용", "1", new BigDecimal("40")},
                new Object[]{"매출", "2", new BigDecimal("120")});

        assertThat(compare(shuffled).isPass()).isTrue();
    }

    @Test
    void sameRowGroupsInAnyOrder_sameVerdict_evenWhenValuesLookAlikeAsText() {
        List<String> names = List.of("k", "v");
        List<ColumnType> types = List.of(ColumnType.VARCHAR, ColumnType.DECIMAL);
        SqlResult gold = result(names, types,
                new Object[]{null, new BigDecimal("1")},
                new Object[]{"", new BigDecimal("1")},
                new Object[]{7, new BigDecimal("2")},
                new Object[]{"7.0", new BigDecimal("2")});
        SqlResult predSameOrder = result(names, types,
                new Object[]{null, new BigDecimal("1")},
                new Object[]{"", new BigDecimal("1")},
                new Object[]{7, new BigDecimal("2")},
                new Object[]{"7.0", new BigDecimal("2")});
        SqlResult predReordered = result(names, types,
                new Object[]{"", new BigDecimal("1")},
                new Object[]{null, new BigDecimal("1")},
                new Object[]{"7.0", new BigDecimal("2")},
                new Object[]{7, new BigDecimal("2")});

        SqlResultEvaluator evaluator = new SqlResultEvaluator();
        EvalOptions options = EvalOptions.builder().build();
        assertThat(evaluator.evaluate(gold, predSameOrder, options, true).isPass()).isTrue();
        assertThat(evaluator.evaluate(gold, predReordered, options, true).isPass()).isTrue();

        // 같은 값으로 보지 않는다는 뜻이기도 하다 — NULL 과 '' 의 짝 값을 뒤바꾸면 행 대응에서 떨어진다.
        SqlResult predSwapped = result(names, types,
                new Object[]{"", new BigDecimal("2")},
                new Object[]{null, new BigDecimal("1")},
                new Object[]{7, new BigDecimal("1")},
                new Object[]{"7.0", new BigDecimal("2")});
        SqlEvalResult swapped = evaluator.evaluate(gold, predSwapped, options, true);
        assertThat(swapped.isPass()).isFalse();
        assertThat(swapped.getCategory()).isEqualTo(SqlEvalResult.Category.ROW_MATCH);
    }

    /** 값 모음이 같은 측정값 둘은 컬럼만으로 짝을 못 가른다 — 행까지 맞는 짝이 있으면 Pass, 없으면 Fail 이다. */
    @Test
    void measuresWithTheSameValues_arePairedByRows() {
        List<ColumnType> types = List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL);
        SqlResult gold = result(List.of("k", "in_amt", "out_amt"), types,
                new Object[]{"a", new BigDecimal("1"), new BigDecimal("2")},
                new Object[]{"b", new BigDecimal("2"), new BigDecimal("3")},
                new Object[]{"c", new BigDecimal("3"), new BigDecimal("1")});
        SqlResult predOtherColumnOrder = result(List.of("k", "o", "i"), types,
                new Object[]{"a", new BigDecimal("2"), new BigDecimal("1")},
                new Object[]{"b", new BigDecimal("3"), new BigDecimal("2")},
                new Object[]{"c", new BigDecimal("1"), new BigDecimal("3")});
        SqlResult predWrongRows = result(List.of("k", "o", "i"), types,
                new Object[]{"a", new BigDecimal("2"), new BigDecimal("1")},
                new Object[]{"b", new BigDecimal("3"), new BigDecimal("3")},
                new Object[]{"c", new BigDecimal("1"), new BigDecimal("2")});

        SqlResultEvaluator evaluator = new SqlResultEvaluator();
        EvalOptions options = EvalOptions.builder().build();
        SqlEvalResult paired = evaluator.evaluate(gold, predOtherColumnOrder, options, true);
        assertThat(paired.isPass()).isTrue();
        assertThat(paired.getColumnMatches()).extracting(SqlEvalResult.ColumnMatch::getPredColumn)
                .containsExactly("k", "i", "o");

        SqlEvalResult wrong = evaluator.evaluate(gold, predWrongRows, options, true);
        assertThat(wrong.isPass()).isFalse();
        assertThat(wrong.getCategory()).isEqualTo(SqlEvalResult.Category.ROW_MATCH);
    }

    /** 곁가지 — 편 결과의 측정값 컬럼 이름이 AST 덤프가 아니라 원문 표기로 나온다. */
    @Test
    void unpivotedMeasureColumnIsNamedByItsSourceExpression() {
        SqlEvalResult r = compare(predLong(
                new BigDecimal("100"), new BigDecimal("120"),
                new BigDecimal("40"), new BigDecimal("50")));

        assertThat(r.getColumnMatches()).extracting(SqlEvalResult.ColumnMatch::getGoldColumn)
                .anyMatch(n -> n.toLowerCase().startsWith("sum_"))
                .noneMatch(n -> n.contains("Identifier"));
    }
}
