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
 * Purpose: incident (2026-09 PoC 관측) — pred 가 컬럼 하나를 안 실었을 뿐인데 실패 사유가
 *          "칼럼 데이터 불일치 … WHERE 조건 또는 GROUP BY 조건 확인 필요" 로 나가, 운영자와 담당자가
 *          두 번 "값이 틀렸다" 로 오독했다. 컬럼 자리를 고정해 비교하므로 빠진 컬럼 뒤가 한 칸씩 밀려
 *          매칭이 줄줄이 깨진 것이었다.
 *          invariant — 실패 사유는 고칠 자리를 맞게 가리켜야 한다. 안 실린 컬럼은 "누락" 이라고 말하고
 *          뒤가 밀렸다는 것도 말한다. 값이 다른 것은 이름이 대응되는 컬럼에 대해서만 말한다.
 *          (CLAUDE.md `Testing > Test purpose` — incident · invariant)
 *
 * Rule: SE-I3
 */
class MissingColumnIsNotAValueMismatchTest {

    private static SqlResult result(List<String> names, List<ColumnType> types, Object[]... rows) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) cols.add(new ColumnHeader(names.get(i), types.get(i), null, null));
        return new SqlResult(cols, new ArrayList<>(List.of(rows)));
    }

    private static SqlEvalResult evaluate(SqlResult gold, SqlResult pred) {
        return new SqlResultEvaluator().evaluate(gold, pred, EvalOptions.builder().build());
    }

    /** 관측된 배포의 설정 — 컬럼 자리를 고정해 비교하므로 컬럼 하나가 빠지면 그 뒤가 밀린다. */
    private static SqlEvalResult evaluatePositional(SqlResult gold, SqlResult pred) {
        return new SqlResultEvaluator().evaluate(gold, pred, EvalOptions.builder()
                .ignoreRowOrder(false).ignoreColumnOrder(false).tolerance(0.01).build());
    }

    /** gold 의 가운데 컬럼을 pred 가 안 실었다. 나머지 값은 전부 맞다. */
    @Test
    void aColumnPredDidNotSelect_isReportedAsMissingNotAsWrongValues() {
        SqlResult gold = result(List.of("계정코드", "계좌번호", "금액"),
                List.of(ColumnType.VARCHAR, ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"1010", "A1", new BigDecimal("100")},
                new Object[]{"1020", "B1", new BigDecimal("70")});
        SqlResult pred = result(List.of("계정코드", "금액"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"1010", new BigDecimal("100")},
                new Object[]{"1020", new BigDecimal("70")});

        SqlEvalResult ev = evaluatePositional(gold, pred);

        assertThat(ev.isPass()).isFalse();
        assertThat(ev.getReason())
                .contains("칼럼 누락: 계좌번호")
                .contains("한 칸씩 밀려")
                // 고칠 자리는 WHERE 가 아니라 SELECT 목록이다.
                .doesNotContain("WHERE 조건");
    }

    /** 맨 끝 컬럼이 빠지면 뒤가 밀릴 것이 없다 — 밀림 경고를 달지 않는다. */
    @Test
    void aMissingLastColumn_doesNotClaimAShift() {
        SqlResult gold = result(List.of("계정코드", "금액", "건수"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL, ColumnType.DECIMAL),
                new Object[]{"1010", new BigDecimal("100"), new BigDecimal("3")});
        SqlResult pred = result(List.of("계정코드", "금액"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"1010", new BigDecimal("100")});

        SqlEvalResult ev = evaluatePositional(gold, pred);

        assertThat(ev.getReason()).contains("칼럼 누락: 건수").doesNotContain("한 칸씩 밀려");
    }

    /** 같은 이름인데 값이 다르면 그것은 값 얘기다 — 누락으로 부르지 않는다. */
    @Test
    void sameNameDifferentValues_staysAValueMismatch() {
        SqlResult gold = result(List.of("계정코드", "금액"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"1010", new BigDecimal("100")});
        SqlResult pred = result(List.of("계정코드", "금액"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"1010", new BigDecimal("999")});

        SqlEvalResult ev = evaluate(gold, pred);

        assertThat(ev.getReason()).contains("칼럼 데이터 불일치: 금액").doesNotContain("누락");
    }

    /**
     * 별칭이 다르고 값도 다르면 이름으로는 가릴 수 없다 — 없는 컬럼을 있다고 말하는 것보다 값이 다르다고
     * 말하는 쪽이 덜 틀린다(고칠 자리를 뒤집지 않는다).
     */
    @Test
    void differentAliasAndDifferentValues_isNotCalledMissing() {
        SqlResult gold = result(List.of("계정코드", "금액"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"1010", new BigDecimal("100")});
        SqlResult pred = result(List.of("계정코드", "amt"),
                List.of(ColumnType.VARCHAR, ColumnType.DECIMAL),
                new Object[]{"1010", new BigDecimal("999")});

        SqlEvalResult ev = evaluate(gold, pred);

        assertThat(ev.getReason()).contains("칼럼 데이터 불일치: 금액").doesNotContain("누락");
    }
}
