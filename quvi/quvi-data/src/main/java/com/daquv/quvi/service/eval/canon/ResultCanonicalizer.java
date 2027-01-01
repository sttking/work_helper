package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.dto.query.ColumnHeader;
import com.daquv.quvi.dto.query.ColumnType;
import com.daquv.quvi.dto.query.SqlResult;
import com.daquv.quvi.service.eval.spill.Cursor;
import com.daquv.quvi.service.eval.spill.Spools;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.dialect.Dialect;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * 비교 전 정규화 — 두 결과를 같은 모양으로 맞춘다. <b>정보 손실이 없는 변환만</b> 둔다.
 *
 * <p>두 가지: 가로로 편 결과를 긴 형태로 펴기 · 합계행 빼기. <b>둘 다 SQL 이 선언한 것을 읽어서</b>
 * 한다(삼중항은 피벗식이, 구분마다 가지를 쓴 모양에서는 {@code UNION ALL} 가지의 라벨과 본문이, 합계행은
 * 묶음절이 선언한다). 이 둘 밖의 변환을 여기 더하려면 그것이
 * 무손실임을 먼저 말해야 한다 — 실행 결과 비교는 원래 거짓 통과를 내고, 모양을 맞춰 통과시키는
 * 장치는 그 위험을 키우는 방향이다.
 *
 * <p>⚠️ 데이터를 보고 추측하는 변환을 여기 더하지 않는다 — 라벨 목록으로 합계행을 찾는 것이 그랬다.
 * 지역코드 {@code 'ALL'} 이나 매출이 0 인 정당한 부서가 합계행으로 찍히면 그 행이 비교에서 통째로
 * 빠지고, pred 가 그 행을 틀리게 내도 통과한다. 선언을 못 읽으면 정규화하지 않는다.
 *
 * <p>⚠️ 코드값 표기 통일(하이픈·공백 제거)을 여기 더하지 않는다. 구분자를 자리 없이 지우는 변환은
 * 단사가 아니라 {@code 1010-01} 과 {@code 10-1001} 이 한 값으로 접힌다 — 무손실 조건을 깨고 다른
 * 계정을 집계한 결과를 통과시킨다. 표기가 다르면 값이 다른 것으로 본다.
 *
 * <p>순수 함수. 입력 캐리어를 바꾸지 않고 필요할 때만 사본을 만든다.
 */
public final class ResultCanonicalizer {

    /**
     * @param notes     적용된 정규화의 한 줄 설명 — 화면에 "무엇을 거쳐 비교했나" 로 실린다
     * @param keyedRows 펴서 만든 차원 축이 있어 <b>행 대응이 답의 일부</b>인가. 참이면 비교기는 컬럼을
     *                  따로따로 정렬해 맞추지 못한다 — 그러면 축을 가로질러 값이 뒤바뀐 결과가 통과한다
     * @param unfolded  한쪽을 폈으면 그 모양, 아니면 null
     */
    public record Canonical(SqlResult gold, SqlResult pred, List<String> notes, boolean keyedRows,
                            Unfolded unfolded) {

        public Canonical(SqlResult gold, SqlResult pred, List<String> notes) {
            this(gold, pred, notes, false, null);
        }

        /** 이 gold 의 열이 저작된 gold 결과의 어느 열에서 왔는가. SQL 에 적힌 라벨로 세운 축은 비었다. */
        public Set<Integer> authoredGold(int column) {
            return unfolded == null || unfolded.pred() ? Set.of(column)
                    : unfolded.authored(column, gold.columnCount());
        }

        /** {@link #authoredGold} 의 pred 쪽. */
        public Set<Integer> authoredPred(int column) {
            return unfolded == null || !unfolded.pred() ? Set.of(column)
                    : unfolded.authored(column, pred.columnCount());
        }
    }

    /**
     * 한쪽을 펴서 세운 결과의 열 배치 — 그쪽 결과는 저작된 SQL 의 투영과 더는 하나씩 대응하지 않는다. 투영 중
     * {@code folded} 자리는 행으로 내려갔고, 나머지 투영이 순서대로 앞에 남고, 그 뒤에 축 열 하나와 측정값 열
     * {@code measureColumns} 개가 붙는다. SQL 을 다시 읽는 쪽(roll-up 검사)은 펴기를 다시 짐작하지 않고 이것으로 읽는다.
     *
     * @param pred           편 쪽이 pred 인가(아니면 gold)
     * @param folded         행으로 내린 열의 자리 — 편 쪽의 펴기 전 결과 기준
     * @param axis           펴서 만든 축의 차원 컬럼. 라벨로 세웠으면 null — 그 축은 상대 결과의 {@code axisAtOther} 열이다
     * @param axisAtOther    라벨로 세웠을 때 상대 결과에서 라벨이 실린 열. 아니면 -1
     * @param measures       측정값 열마다 세로 형태로 쓴 집계식(사본). 라벨로 세운 쪽은 열마다 다른 소스·조건을 세어
     *                       하나의 식이 없으므로 비어 있다
     */
    public record Unfolded(boolean pred, Set<Integer> folded, Expression axis, int axisAtOther,
                           List<Expression> measures, int measureColumns) {

        // 측정값 열은 행으로 내린 열 전부에서 온다 — 측정값이 여럿이어도 열마다 가르지 않는다.
        private Set<Integer> authored(int column, int width) {
            int axisAt = width - measureColumns - 1;
            if (column == axisAt) return Set.of();
            if (column > axisAt) return folded;
            int at = -1;
            for (int left = column; left >= 0; ) {
                if (!folded.contains(++at)) left--;
            }
            return Set.of(at);
        }

        static Unfolded byPivot(boolean pred, PivotShape.Shape bound) {
            List<Expression> measures = new ArrayList<>();
            for (PivotShape.MeasureGroup g : bound.groups()) measures.add(g.longForm());
            return new Unfolded(pred, Set.copyOf(bound.pivotColumnIndexes()), bound.dim(), -1,
                    List.copyOf(measures), measures.size());
        }

        static Unfolded byLabels(boolean pred, ConditionalColumnShape.Shape wide, BranchLabelShape.Shape narrow) {
            return new Unfolded(pred, Set.copyOf(wide.columnIndexes()), null, narrow.labelColumn(),
                    List.of(), narrow.measureColumns().size());
        }
    }

    static final String ZERO_FILL_WARNING = "warning: gold fills empty pivot cells with 0 (ELSE 0 / COALESCE(..., 0))."
            + " A 0 is compared as a row, not as no row, so an answer with no row there does not match;"
            + " leave those cells NULL in gold";

    private ResultCanonicalizer() {
    }

    private static boolean isWide(String sql, Dialect dialect) {
        return PivotShape.detect(sql, dialect).isPresent() || PivotShape.fillsEmptyCellsWithZero(sql, dialect);
    }

    public static Canonical canonicalize(String goldSql, String predSql, Dialect dialect,
                                         SqlResult gold, SqlResult pred) {
        return canonicalize(goldSql, predSql, dialect, gold, pred, null);
    }

    /** @param notations Notation 조회. null 이면 표기를 바꾸지 않는다 */
    public static Canonical canonicalize(String goldSql, String predSql, Dialect dialect,
                                         SqlResult gold, SqlResult pred, DeclaredNotation.Lookup notations) {
        List<String> notes = new ArrayList<>();
        // 0 은 행 없음이 아니다 — 비교는 그대로 두고, gold 를 고칠 사람에게 왜 어긋날 수 있는지만 알린다.
        if (PivotShape.fillsEmptyCellsWithZero(goldSql, dialect) && !isWide(predSql, dialect)) {
            notes.add(ZERO_FILL_WARNING);
        }
        if (gold == null || pred == null || gold.isEmpty() || pred.isEmpty()) {
            return new Canonical(gold, pred, notes);
        }
        boolean keyedRows = false;
        Unfolded unfolded = null;

        // A0 — 선언된 Notation. 값 단위 변환이라 모양을 맞추는 A1·A2 보다 먼저 한다.
        SqlResult g = DeclaredNotation.apply(gold, goldSql, dialect, notations, "gold", notes);
        SqlResult p = DeclaredNotation.apply(pred, predSql, dialect, notations, "pred", notes);

        // A2 — 합계행. SQL 이 선언한 쪽에서만 뺀다(한쪽만 ROLLUP 이면 그쪽만 줄어든다).
        // 표식의 자리는 SQL 투영의 자리라서 결과가 아직 투영 모양일 때, 곧 A1·A1a 로 펴기 전에 읽는다 —
        // 펴면 피벗 컬럼이 빠지고 차원·측정 컬럼이 뒤에 붙어 뒤쪽 자리가 다른 컬럼을 가리킨다.
        g = dropDeclared(g, goldSql, dialect, "gold", notes);
        p = dropDeclared(p, predSql, dialect, "pred", notes);

        // A1a — 한쪽이 UNION ALL 가지로 구분을 세로로 세웠고 다른 쪽이 열마다 다른 조건으로 가로로 놓았으면,
        // 가지의 라벨을 열에 짝지어 가로 쪽을 세로로 세운다. 차원 컬럼이 없어 A1 의 피벗 읽기가 닿지 않는 모양이고,
        // 라벨이 선언으로 붙으므로 A1 보다 먼저 본다(A1 은 이 모양의 pred 를 차원 값으로만 세워 라벨을 잃는다).
        Labelled labelled = unpivotByLabels(g, goldSql, p, predSql, dialect, notes);
        if (labelled != null) {
            g = labelled.gold();
            p = labelled.pred();
            keyedRows = true;
            unfolded = labelled.unfolded();
        } else {
            // A1 — 한쪽만 가로로 편 것으로 읽혔을 때 그쪽을 긴 형태로 편다. 양쪽 다 가로면 그대로 비교된다.
            Optional<PivotShape.Shape> goldShape = PivotShape.detect(goldSql, dialect);
            Optional<PivotShape.Shape> predShape = PivotShape.detect(predSql, dialect);
            if (goldShape.isPresent() && predShape.isEmpty()) {
                PivotShape.Shape bound = goldShape.get().boundTo(g.columnCount());
                SqlResult unpivoted = bound == null ? null : unpivotIfItAligns("gold", g, bound, p, notes);
                if (unpivoted != null) {
                    g = unpivoted;
                    keyedRows = true;
                    unfolded = Unfolded.byPivot(false, bound);
                }
            } else if (predShape.isPresent() && goldShape.isEmpty()) {
                PivotShape.Shape bound = predShape.get().boundTo(p.columnCount());
                SqlResult unpivoted = bound == null ? null : unpivotIfItAligns("pred", p, bound, g, notes);
                if (unpivoted != null) {
                    p = unpivoted;
                    keyedRows = true;
                    unfolded = Unfolded.byPivot(true, bound);
                }
            }
        }

        return new Canonical(g, p, notes, keyedRows, unfolded);
    }

    // -- A2 ----------------------------------------------------------------

    private static SqlResult dropDeclared(SqlResult result, String sql, Dialect dialect,
                                          String side, List<String> notes) {
        RollupShape.Shape shape = RollupShape.detect(sql, dialect).orElse(null);
        if (shape == null) return result;
        List<Object[]> kept = Spools.newRows(Spools.scopeOf(result.rows()));
        try (Cursor<Object[]> c = Cursor.of(result.rows())) {
            while (c.hasNext()) {
                Object[] row = c.next();
                if (!shape.isSummary(row)) kept.add(row);
            }
        }
        int dropped = result.rows().size() - kept.size();
        // 전부 합계행이면 그 결과의 답은 합계 자체다 — 빼면 비교할 것이 남지 않는다.
        if (dropped == 0 || kept.isEmpty()) {
            Spools.discard(kept);
            return result;
        }
        notes.add(side + " summary rows dropped — declared by " + shape.declaration()
                + " (" + dropped + " rows)");
        return new SqlResult(result.columns(), kept);
    }

    // -- A1a ---------------------------------------------------------------

    private record Labelled(SqlResult gold, SqlResult pred, Unfolded unfolded) {
    }

    /** 가지 쪽이 어느 쪽이든 — 가로 쪽을 세운 결과를 양쪽 자리에 담아 돌려준다. 해당 모양이 아니면 null. */
    private static Labelled unpivotByLabels(SqlResult g, String goldSql, SqlResult p, String predSql,
                                            Dialect dialect, List<String> notes) {
        Optional<BranchLabelShape.Shape> goldBranches = BranchLabelShape.detect(goldSql, dialect);
        if (goldBranches.isPresent()) {
            Optional<ConditionalColumnShape.Shape> predColumns = ConditionalColumnShape.detect(predSql, dialect);
            if (predColumns.isEmpty()) return null;
            SqlResult up = labelledUnpivotIfItAligns("pred", p, predColumns.get(), g, goldBranches.get(), notes);
            return up == null ? null
                    : new Labelled(g, up, Unfolded.byLabels(true, predColumns.get(), goldBranches.get()));
        }
        Optional<BranchLabelShape.Shape> predBranches = BranchLabelShape.detect(predSql, dialect);
        if (predBranches.isEmpty()) return null;
        Optional<ConditionalColumnShape.Shape> goldColumns = ConditionalColumnShape.detect(goldSql, dialect);
        if (goldColumns.isEmpty()) return null;
        SqlResult up = labelledUnpivotIfItAligns("gold", g, goldColumns.get(), p, predBranches.get(), notes);
        return up == null ? null
                : new Labelled(up, p, Unfolded.byLabels(false, goldColumns.get(), predBranches.get()));
    }

    /** 짝을 못 지은 이유도 기록에 남긴다 — 사람이 고칠 자리다. */
    private static SqlResult labelledUnpivotIfItAligns(String side, SqlResult wide, ConditionalColumnShape.Shape shape,
                                                       SqlResult narrow, BranchLabelShape.Shape branches,
                                                       List<String> notes) {
        List<String> reasons = new ArrayList<>();
        LabelPairing.Paired paired = LabelPairing.unpivot(wide, shape, narrow, branches, reasons);
        if (paired == null) {
            for (String r : reasons) notes.add(side + " not unpivoted — " + r);
            return null;
        }
        String what = side + " unpivoted by the other side's UNION ALL labels " + branches.labels()
                + " (" + shape.columns().size() + " columns → rows, paired by "
                + (paired.byCondition() ? "condition" : "source")
                + (paired.eliminated() ? ", last one by elimination" : "") + ")";
        return keepIfGapDidNotGrow(what, "", wide, paired.unpivoted(), narrow, notes);
    }

    // -- A1 ----------------------------------------------------------------

    /**
     * 한쪽을 펴되, 펴서 두 결과의 행 수 차이가 펴기 전보다 커지면 되돌린다(null).
     *
     * <p>⛔ "한쪽만 읽혔다" 는 "한쪽만 가로다" 가 아니다. 피벗 조건이 리터럴이 아닌 쪽(CTE 상수·날짜
     * 산술로 만든 값)은 {@link PivotShape} 가 못 읽어 세로로 보이고, 그때 읽힌 쪽만 펴면 같은 모양의
     * 두 결과가 편 컬럼 수만큼 갈려 맞는 답이 Undecidable로 떨어진다(2026-09-23, 50행 vs
     * 50행이 50 vs 150 으로). 펴는 목적이 행 수를 맞추는 것이므로 차이가 커졌다면 잘못 편 것이다 —
     * 상대가 맞는 세로 답이면 편 쪽 행 수가 상대와 같아지므로, 이 되돌림은 맞는 답을 건드리지 않는다.
     */
    private static SqlResult unpivotIfItAligns(String side, SqlResult wide, PivotShape.Shape shape,
                                               SqlResult other, List<String> notes) {
        SqlResult unpivoted = Unpivot.apply(wide, shape,
                LabelCells.against(shape.groups().get(0).dimValues(), other, -1));
        if (unpivoted == null) return null;
        String what = side + " unpivoted by " + shape.dimColumn()
                + " (" + shape.pivotColumnIndexes().size() + " columns → rows)";
        return keepIfGapDidNotGrow(what,
                "; the other side is probably pivoted too, by conditions the reader cannot evaluate",
                wide, unpivoted, other, notes);
    }

    /** 펴서 {@code other} 와의 행 수 차이가 커졌으면 {@code after} 의 spool 을 버리고 null — A1·A1a 가 함께 쓰는 되돌림 규칙. */
    private static SqlResult keepIfGapDidNotGrow(String what, String revertHint, SqlResult before,
                                                 SqlResult after, SqlResult other, List<String> notes) {
        int gapBefore = Math.abs(before.rowCount() - other.rowCount());
        int gapAfter = Math.abs(after.rowCount() - other.rowCount());
        if (gapAfter > gapBefore) {
            notes.add(what + " reverted — row gap grew " + gapBefore + " → " + gapAfter + revertHint);
            Spools.discard(after.rows());
            return null;
        }
        notes.add(what);
        return after;
    }

    /** 가로 → 세로. 투영 자리와 결과 헤더가 하나씩 대응할 때만 편다(대응이 안 맞으면 null). */
    static final class Unpivot {
        private Unpivot() {
        }

        static SqlResult apply(SqlResult wide, PivotShape.Shape declared, Function<String, Object> labelCell) {
            PivotShape.Shape shape = declared.boundTo(wide.columnCount());
            if (shape == null) return null;
            Set<Integer> pivotIdx = new HashSet<>(shape.pivotColumnIndexes());
            List<ColumnHeader> columns = new ArrayList<>();
            List<Integer> keep = new ArrayList<>();
            for (int i = 0; i < wide.columnCount(); i++) {
                if (!pivotIdx.contains(i)) {
                    keep.add(i);
                    columns.add(wide.columns().get(i));
                }
            }
            columns.add(new ColumnHeader(shape.dimColumn(), ColumnType.VARCHAR, null, null));
            for (PivotShape.MeasureGroup group : shape.groups()) {
                int first = group.columnIndexes().get(0);
                ColumnHeader src = wide.columns().get(first);
                columns.add(new ColumnHeader(group.aggKind().toLowerCase(Locale.ROOT) + "_" + group.measureLabel(),
                        src.type(), src.precision(), src.scale()));
            }
            List<String> dimValues = shape.groups().get(0).dimValues();
            List<Object[]> rows = Spools.newRows(Spools.scopeOf(wide.rows()));
            for (Object[] row : wide.rows()) {
                for (int v = 0; v < dimValues.size(); v++) {
                    Object[] out = new Object[columns.size()];
                    int k = 0;
                    for (int idx : keep) out[k++] = idx < row.length ? row[idx] : null;
                    out[k++] = labelCell.apply(dimValues.get(v));
                    boolean allNull = true;
                    for (PivotShape.MeasureGroup group : shape.groups()) {
                        int idx = group.columnIndexes().get(v);
                        Object m = idx < row.length ? row[idx] : null;
                        if (m != null) allNull = false;
                        out[k++] = m;
                    }
                    // 측정값이 전부 NULL 인 자리는 긴 형태에 행이 없다 — 가로 형태가 빈 칸을 채운 것이다.
                    if (!allNull) rows.add(out);
                }
            }
            return new SqlResult(columns, rows);
        }
    }
}
