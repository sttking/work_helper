package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.dto.eval.Verdict;
import com.daquv.quvi.service.eval.ResultComparison;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 같은 묶음 단위에서 행 수가 다르면 그것만으로 답이 다른 것이라 판정은 실패이고,
 *          그 실패 사유만 읽고 "왜 한쪽에 행이 없는가" 가 판단돼야 한다. 한쪽 SQL 에만 걸린 WHERE
 *          조건은 그 이유를 SQL 이 이미 말해 둔 자리이므로 사유에 옮겨 적는다 — 다만 그것은 설명일
 *          뿐이라 판정을 바꾸지 않는다(조건 차이가 있다고 Undecidable로 접지 않는다).
 *          (CLAUDE.md `Testing > Test purpose` — invariant)
 *
 * Rule: SE-I77
 */
class FilterDifferenceInReasonTest {

    private static SqlResult result(List<String> names, List<ColumnType> types, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) cols.add(new ColumnHeader(names.get(i), types.get(i), null, null));
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }

    private static SqlResult byRegion(Object[]... rows) {
        return result(List.of("지역", "금액"), List.of(ColumnType.VARCHAR, ColumnType.DECIMAL), rows);
    }

    private static SqlEvalResult compare(String goldSql, String predSql, SqlResult gold, SqlResult pred) {
        return ResultComparison.compare(goldSql, predSql, "postgres", gold, pred,
                EvalOptions.builder().build(), (t, c) -> Optional.empty());
    }

    @Test
    void theConditionOnlyPredHas_isNamedInTheFailureReason() {
        SqlEvalResult ev = compare(
                "SELECT 지역, SUM(금액) AS 금액 FROM 전표 GROUP BY 지역",
                "SELECT 지역, SUM(금액) AS 금액 FROM 전표 WHERE 지역 <> 'ALL' GROUP BY 지역",
                byRegion(new Object[]{"서울", new BigDecimal("100")},
                        new Object[]{"부산", new BigDecimal("50")},
                        new Object[]{"ALL", new BigDecimal("70")}),
                byRegion(new Object[]{"서울", new BigDecimal("100")},
                        new Object[]{"부산", new BigDecimal("50")}));

        assertThat(ev.getVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(ev.getReason())
                .contains("행 수 불일치")
                .contains("Gold 3행 / 예측 2행")
                .contains("예측 SQL 에만 있는 조건")
                .contains("지역 <> 'ALL'");
    }

    @Test
    void theConditionOnlyGoldHas_isNamedToo() {
        SqlEvalResult ev = compare(
                "SELECT 지역, SUM(금액) AS 금액 FROM 전표 WHERE 금액 > 0 GROUP BY 지역",
                "SELECT 지역, SUM(금액) AS 금액 FROM 전표 GROUP BY 지역",
                byRegion(new Object[]{"서울", new BigDecimal("100")}),
                byRegion(new Object[]{"서울", new BigDecimal("100")},
                        new Object[]{"부산", new BigDecimal("0")}));

        assertThat(ev.getReason()).contains("Gold SQL 에만 있는 조건").contains("금액 > 0");
    }

    /** 원인이 SQL 에 적혀 있으면 그것만 싣는다 — 일반 힌트(WHERE·JOIN·GROUP BY 나열)를 곁들이면 무엇을 고칠지 다시 풀어 읽어야 한다. */
    @Test
    void theNamedCondition_replacesTheGenericHint() {
        SqlEvalResult ev = compare(
                "SELECT 연도, SUM(금액) AS 금액 FROM 전표 WHERE 연도 IN (2024, 2025) GROUP BY 연도",
                "SELECT 연도, SUM(금액) AS 금액 FROM 전표 GROUP BY 연도",
                result(List.of("연도", "금액"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                        new Object[]{2024, new BigDecimal("100")},
                        new Object[]{2025, new BigDecimal("50")}),
                result(List.of("연도", "금액"), List.of(ColumnType.INTEGER, ColumnType.DECIMAL),
                        new Object[]{2023, new BigDecimal("70")},
                        new Object[]{2024, new BigDecimal("100")},
                        new Object[]{2025, new BigDecimal("50")}));

        assertThat(ev.getVerdict()).isEqualTo(Verdict.FAIL);
        assertThat(ev.getReason())
                .isEqualTo("행 수 불일치 · Gold 2행 / 예측 3행 — Gold SQL 에만 있는 조건: 연도 IN (2024, 2025)");
    }

    /** 양쪽이 공유하는 조건은 이유가 아니다 — 한쪽에만 있는 것만 싣는다. */
    @Test
    void sharedConditionsAreNotNamed() {
        SqlEvalResult ev = compare(
                "SELECT 지역, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 GROUP BY 지역",
                "SELECT 지역, SUM(금액) AS 금액 FROM 전표 WHERE 연도 = 2025 AND 지역 <> 'ALL' GROUP BY 지역",
                byRegion(new Object[]{"서울", new BigDecimal("100")},
                        new Object[]{"ALL", new BigDecimal("70")}),
                byRegion(new Object[]{"서울", new BigDecimal("100")}));

        assertThat(ev.getReason()).contains("지역 <> 'ALL'").doesNotContain("연도");
    }

    /** 설명일 뿐이다 — 조건이 달라도 값이 맞으면 통과는 통과다. */
    @Test
    void theNoteDoesNotChangeTheVerdict() {
        SqlResult same = byRegion(new Object[]{"서울", new BigDecimal("100")});
        SqlEvalResult ev = compare(
                "SELECT 지역, SUM(금액) AS 금액 FROM 전표 GROUP BY 지역",
                "SELECT 지역, SUM(금액) AS 금액 FROM 전표 WHERE 지역 <> 'ALL' GROUP BY 지역",
                same, byRegion(new Object[]{"서울", new BigDecimal("100")}));

        assertThat(ev.isPass()).isTrue();
        assertThat(ev.getReason() == null || !ev.getReason().contains("WHERE 조건")).isTrue();
    }
}
