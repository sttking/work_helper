package com.daquv.quvi.service.eval;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.dto.eval.EvalOptions;
import com.daquv.quvi.dto.eval.SqlEvalResult;
import com.daquv.quvi.service.eval.spill.SpillScope;
import com.daquv.quvi.util.JsonMappers;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Purpose: invariant — 채점의 판정과 사유(예시 값·정규화 기록까지)는 gold·pred 행이 힙에 있든 디스크로 갔든 같다.
 * 결과 비교의 격자 사례마다 행을 바꾼 변형을 만들어, 힙 목록으로 비교한 것과 아주 작은 힙 예산의 채점 범위에
 * 넣어 거의 전부 디스크로 보낸 것을 견준다. 한쪽만 범위에 든 비교도 섞는다.
 *
 * Rule: SE-I5, SE-I79
 */
class GradingVerdictIndependentOfSpillTest {

    private static final ObjectMapper JSON = JsonMappers.DEFAULT;
    private static final long[] BUDGETS = {13, 300};

    @TempDir
    Path spillDir;

    @Test
    void verdictAndReasonDoNotDependOnWhereTheRowsLive() throws Exception {
        Random rnd = new Random(20261013L);
        for (ResultComparisonMatrixTest.Case c : ResultComparisonMatrixTest.cases()) {
            SqlResult gold = ResultComparisonMatrixTest.read(c.gold());
            SqlResult pred = ResultComparisonMatrixTest.read(c.pred());
            check(c, gold, pred, rnd);
            for (int v = 0; v < 2; v++) {
                SqlResult g = vary(gold, 30 + rnd.nextInt(120), rnd);
                SqlResult p = g.columnCount() == pred.columnCount() && rnd.nextBoolean()
                        ? shuffledWithEdits(g, rnd)
                        : vary(pred, g.rowCount() + rnd.nextInt(3) - 1, rnd);
                check(c, g, p, rnd);
            }
        }
    }

    private void check(ResultComparisonMatrixTest.Case c, SqlResult gold, SqlResult pred, Random rnd)
            throws Exception {
        EvalOptions options = options(rnd, gold.columnCount());
        boolean notation = rnd.nextInt(3) == 0;
        String inHeap = JSON.writeValueAsString(compare(c, copy(gold), copy(pred), options, notation));
        long budget = BUDGETS[rnd.nextInt(BUDGETS.length)];
        boolean onlyGold = rnd.nextInt(4) == 0;
        try (SpillScope scope = SpillScope.onDisk(spillDir, budget, 0)) {
            SqlResult g = spool(gold, scope);
            SqlResult p = onlyGold ? copy(pred) : spool(pred, scope);
            String onDisk = JSON.writeValueAsString(compare(c, g, p, options, notation));
            assertThat(onDisk).as("%s (budget %d)", c.name(), budget).isEqualTo(inHeap);
        }
        try (Stream<Path> left = Files.list(spillDir)) {
            assertThat(left).as("닫은 범위의 파일").isEmpty();
        }
    }

    private static SqlEvalResult compare(ResultComparisonMatrixTest.Case c, SqlResult gold, SqlResult pred,
                                         EvalOptions options, boolean notation) {
        return ResultComparison.compare(c.goldSql(), c.predSql(), "postgres", gold, pred, options,
                ResultComparisonMatrixTest.LOOKUP, notation ? (table, column) -> Optional.of("####-##") : null);
    }

    private static EvalOptions options(Random rnd, int goldColumns) {
        EvalOptions.EvalOptionsBuilder b = EvalOptions.builder()
                .ignoreRowOrder(rnd.nextInt(4) != 0)
                .ignoreColumnOrder(rnd.nextInt(3) != 0)
                .allowExtraColumn(rnd.nextBoolean())
                .tolerance(new double[]{0, 0.01, 1}[rnd.nextInt(3)])
                .allowWiderRange(new Boolean[]{null, true, false}[rnd.nextInt(3)]);
        if (rnd.nextInt(3) == 0 && goldColumns > 1) {
            b.conditionCols(List.of(0, goldColumns - 1));
        }
        return b.build();
    }

    /** 원래 열의 값에서 뽑되 NULL·빈 값·공백·대소문자·숫자 표기와 크기를 흔든다. */
    private static SqlResult vary(SqlResult base, int rows, Random rnd) {
        List<Object[]> out = new ArrayList<>();
        for (int i = 0; i < Math.max(0, rows); i++) {
            Object[] row = new Object[base.columnCount()];
            for (int c = 0; c < row.length; c++) {
                Object v = base.rows().isEmpty() ? "x" : base.rows().get(rnd.nextInt(base.rowCount()))[c];
                row[c] = shake(v, rnd);
            }
            out.add(row);
        }
        return new SqlResult(new ArrayList<ColumnHeader>(base.columns()), out);
    }

    private static Object shake(Object v, Random rnd) {
        return switch (rnd.nextInt(16)) {
            case 0 -> null;
            case 1 -> "";
            case 2 -> v == null ? " a " : " " + v + " ";
            case 3 -> v == null ? "B" : v.toString().toUpperCase();
            case 4 -> v instanceof BigDecimal d ? d.doubleValue() : v;
            case 5 -> v instanceof BigDecimal d ? d.toPlainString() : v;
            case 6 -> v instanceof BigDecimal d ? d.add(new BigDecimal("0.005")) : v;
            case 7 -> v instanceof BigDecimal d ? d.add(BigDecimal.valueOf(rnd.nextInt(5) - 2)) : v;
            default -> v;
        };
    }

    private static SqlResult shuffledWithEdits(SqlResult g, Random rnd) {
        List<Object[]> rows = new ArrayList<>();
        for (Object[] row : g.rows()) rows.add(row.clone());
        Collections.shuffle(rows, rnd);
        for (int i = 0; i < rnd.nextInt(3) && !rows.isEmpty(); i++) {
            Object[] row = rows.get(rnd.nextInt(rows.size()));
            int c = rnd.nextInt(row.length);
            row[c] = shake(row[c], rnd);
        }
        return new SqlResult(new ArrayList<>(g.columns()), rows);
    }

    private static SqlResult spool(SqlResult r, SpillScope scope) {
        List<Object[]> rows = scope.newRows();
        for (Object[] row : r.rows()) rows.add(row.clone());
        return new SqlResult(r.columns(), rows);
    }

    private static SqlResult copy(SqlResult r) {
        List<Object[]> rows = new ArrayList<>();
        for (Object[] row : r.rows()) rows.add(row.clone());
        return new SqlResult(r.columns(), rows);
    }
}
