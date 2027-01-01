package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.MaskDisplay;
import com.daquv.quvi.dto.eval.EvalComparisonResult;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.entity.ColumnAdditivity;
import com.daquv.quvi.entity.MaskFormat;
import com.daquv.quvi.service.sql.mask.SensitiveMasker;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 불일치 사유가 민감 컬럼의 값을 원본과 다른 글자(30자에서 자른 긴 값, 끝자리 0 을 뗀 숫자)로
 * 적어도, 그 결과의 Masking 재료로 치환하면 사유에 원본 조각이 남지 않는다. 치환은 글자 그대로만 맞히므로 원본만
 * 재료에 두면 가려야 할 사람의 채점 화면에 값 조각이 보인다. 두 결과 표 어디에도 없는 값(Notation 의 구분자를 뺀
 * 값·roll-up 으로 합친 값)도 가려지는 열에서 왔으면 같다 — 가리지 않는 열의 값은 사유에 그대로 남는다.
 *
 * Rule: DM-O8
 */
class FailReasonValueIsMaskedInWrittenFormTest {

    private static final String LONG_EMAIL = "someone.with.a.rather.long.address@example.com";

    @Test
    void reasonOfASensitiveColumnLeavesNoFragmentOfTheOriginal() {
        List<ColumnHeader> cols = List.of(
                new ColumnHeader("email", ColumnType.VARCHAR), new ColumnHeader("amt", ColumnType.DECIMAL));
        SqlResult gold = result(cols, new Object[]{LONG_EMAIL, new BigDecimal("1234.50")});
        SqlResult pred = result(cols, new Object[]{"other@example.com", new BigDecimal("999.25")});
        String reason = new SqlResultEvaluator().evaluate(gold, pred, EvalOptions.builder().build()).getReason();
        // 사유가 실제로 원본과 다른 꼴로 적는다는 전제 — 이것이 깨지면 아래 단언은 아무것도 지키지 않는다.
        assertThat(reason).contains(LONG_EMAIL.substring(0, 30) + "…").doesNotContain(LONG_EMAIL)
                .contains("gold=1234.5,").doesNotContain("1234.50");

        Map<Integer, MaskFormat> plan = Map.of(0, MaskFormat.FULL, 1, MaskFormat.FULL);
        EvalComparisonResult r = EvalComparisonResult.builder().goldResult(gold).predResult(pred).build();
        MaskDisplay material = EvalComparisonJudge.maskDisplay(r, plan, plan);

        assertThat(SensitiveMasker.redact(reason, material.values()))
                .doesNotContain("someone.with")
                .doesNotContain("1234.5")
                .doesNotContain("999.25");
    }

    @Test
    void reasonHidesAValueWhoseNotationWasRemovedForComparison() {
        String sql = "SELECT ssn, amt FROM person";
        List<ColumnHeader> cols = List.of(
                new ColumnHeader("ssn", ColumnType.VARCHAR), new ColumnHeader("amt", ColumnType.DECIMAL));
        SqlResult gold = result(cols, new Object[]{"900101-1234567", new BigDecimal("7100")});
        SqlResult pred = result(cols, new Object[]{"880202-2345678", new BigDecimal("8200")});
        SqlEvalResult ev = ResultComparison.compare(sql, sql, "postgres", gold, pred, EvalOptions.builder().build(),
                null, (table, column) -> "ssn".equals(column) ? Optional.of("######-#######") : Optional.empty());
        assertThat(ev.getReason()).contains("9001011234567", "8802022345678");

        assertThat(shown(ev, gold, pred, Map.of(0, MaskFormat.CARD), Map.of(0, MaskFormat.CARD)))
                .doesNotContain("900101", "1234567", "880202", "2345678")
                .contains("7100", "8200");
    }

    private static final String BY_ACCT_AND_MONTH = "SELECT acct, ym, SUM(amt) AS amt FROM ledger GROUP BY acct, ym";
    private static final String BY_ACCT = "SELECT acct, SUM(amt) AS amt FROM ledger GROUP BY acct";

    @Test
    void reasonHidesASumRolledUpFromAMaskedColumn() {
        SqlResult fine = result(List.of(new ColumnHeader("acct", ColumnType.VARCHAR),
                        new ColumnHeader("ym", ColumnType.VARCHAR), new ColumnHeader("amt", ColumnType.DECIMAL)),
                new Object[]{"A", "01", new BigDecimal("5100")}, new Object[]{"A", "02", new BigDecimal("6200")});
        SqlResult coarse = result(List.of(new ColumnHeader("acct", ColumnType.VARCHAR),
                new ColumnHeader("amt", ColumnType.DECIMAL)), new Object[]{"A", new BigDecimal("9900")});
        Map<Integer, MaskFormat> finePlan = Map.of(2, MaskFormat.FULL);
        Map<Integer, MaskFormat> coarsePlan = Map.of(1, MaskFormat.FULL);

        SqlEvalResult predRolledUp = rollUp(BY_ACCT, BY_ACCT_AND_MONTH, coarse, fine);
        assertThat(predRolledUp.getReason()).contains("11300");
        assertThat(shown(predRolledUp, coarse, fine, coarsePlan, finePlan)).doesNotContain("11300", "9900");
        // 합친 열만 가려져도, 상대 쪽의 같은 열만 가려져도 합은 가린다.
        assertThat(shown(predRolledUp, coarse, fine, Map.of(), finePlan)).doesNotContain("11300");
        assertThat(shown(predRolledUp, coarse, fine, coarsePlan, Map.of())).doesNotContain("11300");
        assertThat(shown(predRolledUp, coarse, fine, Map.of(0, MaskFormat.FULL), Map.of(0, MaskFormat.FULL)))
                .contains("11300");

        SqlEvalResult goldRolledUp = rollUp(BY_ACCT_AND_MONTH, BY_ACCT, fine, coarse);
        assertThat(goldRolledUp.getReason()).contains("11300");
        assertThat(shown(goldRolledUp, fine, coarse, finePlan, coarsePlan)).doesNotContain("11300", "9900");
    }

    @Test
    void reasonHidesASumRolledUpFromMaskedColumnsThatWereUnpivoted() {
        String wideSql = "SELECT acct, SUM(CASE WHEN mm = '1' THEN amt END) AS m1, "
                + "SUM(CASE WHEN mm = '2' THEN amt END) AS m2, dept FROM ledger GROUP BY acct, dept";
        String longSql = "SELECT acct, mm, SUM(amt) AS amt FROM ledger GROUP BY acct, mm";
        SqlResult wide = result(List.of(new ColumnHeader("acct", ColumnType.VARCHAR),
                        new ColumnHeader("m1", ColumnType.DECIMAL), new ColumnHeader("m2", ColumnType.DECIMAL),
                        new ColumnHeader("dept", ColumnType.VARCHAR)),
                new Object[]{"A", new BigDecimal("5100"), new BigDecimal("1000"), "x"},
                new Object[]{"A", new BigDecimal("6200"), new BigDecimal("2000"), "y"},
                new Object[]{"B", new BigDecimal("4100"), new BigDecimal("4200"), "x"},
                new Object[]{"C", new BigDecimal("7300"), new BigDecimal("7400"), "x"});
        // 편 행 수(8)와의 차이가 펴기 전(4)보다 커지지 않아야 편 채로 roll-up 한다.
        SqlResult narrow = result(List.of(new ColumnHeader("acct", ColumnType.VARCHAR),
                        new ColumnHeader("mm", ColumnType.VARCHAR), new ColumnHeader("amt", ColumnType.DECIMAL)),
                new Object[]{"A", "1", new BigDecimal("9900")}, new Object[]{"A", "2", new BigDecimal("3000")},
                new Object[]{"B", "1", new BigDecimal("4100")}, new Object[]{"B", "2", new BigDecimal("4200")},
                new Object[]{"C", "1", new BigDecimal("7300")}, new Object[]{"C", "2", new BigDecimal("7400")});
        SqlEvalResult ev = rollUp(longSql, wideSql, narrow, wide);
        assertThat(ev.getReason()).contains("11300");

        // 편 결과에서 합의 자리(3)는 펴기 전 표에서는 dept 다 — 판정은 펴기 전 자리로 해야 한다.
        assertThat(shown(ev, narrow, wide, Map.of(), Map.of(1, MaskFormat.FULL, 2, MaskFormat.FULL)))
                .doesNotContain("11300");
        assertThat(shown(ev, narrow, wide, Map.of(), Map.of(3, MaskFormat.FULL))).contains("11300");
    }

    private static SqlEvalResult rollUp(String goldSql, String predSql, SqlResult gold, SqlResult pred) {
        return ResultComparison.compare(goldSql, predSql, "postgres", gold, pred, EvalOptions.builder().build(),
                (table, column) -> Optional.of(ColumnAdditivity.ADDITIVE));
    }

    /** 채점 화면이 내는 사유. */
    private static String shown(SqlEvalResult ev, SqlResult gold, SqlResult pred,
                                Map<Integer, MaskFormat> goldPlan, Map<Integer, MaskFormat> predPlan) {
        EvalComparisonResult r = EvalComparisonResult.builder().goldResult(gold).predResult(pred).evalResult(ev).build();
        return SensitiveMasker.redact(ev.getReason(), EvalComparisonJudge.maskDisplay(r, goldPlan, predPlan).values());
    }

    private static SqlResult result(List<ColumnHeader> cols, Object[]... rows) {
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }
}
