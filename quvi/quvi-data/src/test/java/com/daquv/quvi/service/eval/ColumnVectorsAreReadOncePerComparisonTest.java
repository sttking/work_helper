package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: property — 결과 비교 한 번은 채점 범위(spill 디렉터리)가 없어도 gold·pred 행을 한쪽에 한 번씩만 읽는다.
 *          컬럼 순서 무시 비교는 gold·pred 컬럼 쌍마다 vector 를 견주므로, 쌍마다 행에서 vector 를 다시 뽑으면
 *          비교 비용이 컬럼 수의 제곱 × 행 수가 된다.
 *          (CLAUDE.md `Testing > Test purpose` — property)
 */
class ColumnVectorsAreReadOncePerComparisonTest {

    private static final int COLUMNS = 5;

    /** 행을 처음부터 훑은 횟수를 센다 — 평가기는 행을 iterator 로만 훑는다. */
    private static final class CountingRows extends ArrayList<Object[]> {
        int reads;

        @Override
        public Iterator<Object[]> iterator() {
            reads++;
            return super.iterator();
        }
    }

    private static CountingRows rows(int rowCount, boolean reversedColumns, int offset) {
        CountingRows rows = new CountingRows();
        for (int r = 0; r < rowCount; r++) {
            Object[] row = new Object[COLUMNS];
            for (int c = 0; c < COLUMNS; c++) {
                int col = reversedColumns ? COLUMNS - 1 - c : c;
                row[c] = "c" + col + "-" + (r + offset);
            }
            rows.add(row);
        }
        return rows;
    }

    private static List<ColumnHeader> headers(String prefix) {
        List<ColumnHeader> cols = new ArrayList<>();
        for (int c = 0; c < COLUMNS; c++) cols.add(new ColumnHeader(prefix + c, ColumnType.VARCHAR));
        return cols;
    }

    @Test
    void matchingWithColumnsInAnotherOrder_readsEachSideOnce() {
        CountingRows gold = rows(20, false, 0);
        CountingRows pred = rows(20, true, 0);

        SqlEvalResult ev = new SqlResultEvaluator().evaluate(new SqlResult(headers("g"), gold),
                new SqlResult(headers("p"), pred), EvalOptions.builder().build());

        assertThat(ev.isPass()).isTrue();
        assertThat(gold.reads).isEqualTo(1);
        assertThat(pred.reads).isEqualTo(1);
    }

    /** 아무 컬럼도 안 맞으면 모든 쌍을 견주고 진단까지 돈다 — 가장 많이 견주는 길. */
    @Test
    void noColumnMatching_readsEachSideOnce() {
        CountingRows gold = rows(20, false, 0);
        CountingRows pred = rows(20, true, 1);

        SqlEvalResult ev = new SqlResultEvaluator().evaluate(new SqlResult(headers("g"), gold),
                new SqlResult(headers("p"), pred), EvalOptions.builder().build());

        assertThat(ev.isPass()).isFalse();
        assertThat(gold.reads).isEqualTo(1);
        assertThat(pred.reads).isEqualTo(1);
    }
}
