package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.sqlast.ComparisonKey;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.PivotAlias;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.AggFunc;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Coalesce;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Distinct;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Filter;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.If;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Null;
import com.daquv.quvi.sqlast.exp.Where;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * 가로로 편 투영 — {@code AGG(CASE WHEN dim = 'v' THEN m END) AS "라벨"} 의 반복 — 을 SQL 에서 읽어낸다.
 *
 * <p>(차원, 값, 측정값) 삼중항은 gold SQL 에 <b>이미 선언돼 있다</b>. 여기서 하는 일은 추측이 아니라
 * 읽어내는 것이고, 못 읽으면 비어 있다(그때는 정규화 없이 비교한다).
 *
 * <p>인식 조건(전부 만족해야 한다 — 하나라도 어긋나면 그 투영은 피벗 컬럼이 아니다):
 * 집계 함수 하나 안에 searched CASE 하나 · WHEN 이 하나 · 조건이 {@code 컬럼 = 리터럴} · ELSE 가 없거나
 * 걸러낸 자리가 집계에 참여하지 않는 값 · 같은 차원 컬럼과 같은 측정식을 가진 투영이 둘 이상. {@code AGG(m) FILTER (WHERE dim = 'v')}
 * 는 같은 값을 내는 다른 표기라 같이 읽는다 — 두 표기를 섞어 쓴 투영도 한 묶음이 된다. {@code COUNT(DISTINCT CASE …)}
 * 처럼 집계 인자를 DISTINCT 가 감싼 것도 읽는다. 빈 칸을 0 으로 채운 {@code COALESCE(<피벗 집계>, 0)} 은 감싼
 * 피벗으로 읽는다 — 그 0 은 펴서도 한 행으로 남는다.
 *
 * <p>차원 컬럼이 없는 가로 — 구분마다 다른 테이블·조건을 세어 열로 놓은 것 — 는 여기서 읽지 않는다.
 * {@link ConditionalColumnShape} 가 읽고 라벨은 상대의 {@code UNION ALL} 가지에서 가져온다.
 *
 * <p>방언이 {@code PIVOT} 절을 직접 주면 그것을 읽는다 — 세 값이 절에 그대로 적혀 있어 역공학할
 * 것이 없다. 다만 편 컬럼이 결과 <b>끝</b>에 붙고 앞쪽 컬럼은 소스 스키마가 정하므로, 자리는 SQL 이
 * 아니라 실제 결과 폭에서 정한다({@link Shape#boundTo}).
 *
 * <p>피벗식은 최외곽 투영에 없을 수 있다 — CTE·파생 테이블 안에서 펴고 바깥은 읽기만 하는 모양이 흔하다.
 * 그래서 바깥이 조건·조인·집계·중복제거 없이 컬럼만 고르는 블록이면 벗기고 안쪽 투영을 읽되, 결과 열
 * 순서는 바깥이 고른 순서를 따른다.
 */
final class PivotShape {

    /**
     * @param measureKey   측정식(DISTINCT 포함)의 비교용 정규형 — 같은 식인지 묶는 데 쓴다. 사람이 읽을 것이 아니다
     * @param measureLabel 측정식의 원문 표기 — 표시용. 판정 사유·정규화 결과 헤더에 실린다
     * @param dimValues    투영 순서대로의 차원 값. {@code columnIndexes} 와 같은 순서다
     * @param longForm     펴서 생긴 측정값 열을 세로 형태로 쓴 집계식({@code AGG([DISTINCT] m)}) — 사본이라 고쳐도 원문 트리와 무관하다
     */
    record MeasureGroup(String measureKey, String measureLabel, String aggKind,
                        List<String> dimValues, List<Integer> columnIndexes, Expression longForm) {
    }

    /**
     * @param projectionCount 최외곽 SELECT 의 투영 수 — 결과 헤더와 자리 대응을 확인하는 데 쓴다
     * @param dim             차원 컬럼 — 펴서 만든 축의 키다
     * @param groups          측정값별 피벗 컬럼 묶음 — 모두 같은 차원 값 목록을 갖는다
     */
    record Shape(int projectionCount, Column dim, List<MeasureGroup> groups) {
        /** {@code projectionCount} 가 이 값이면 자리를 결과 끝에서 센다 — 네이티브 {@code PIVOT} 절. */
        static final int TRAILING = -1;

        /** 차원 컬럼 이름(원문 그대로). */
        String dimColumn() {
            return dim.name();
        }

        List<Integer> pivotColumnIndexes() {
            List<Integer> out = new ArrayList<>();
            for (MeasureGroup g : groups) out.addAll(g.columnIndexes());
            return out;
        }

        /**
         * 실제 결과 폭에 맞춘 사본. 투영을 세어 얻은 모양은 폭이 같을 때만 쓰고, 끝에서 세는 모양은
         * 편 컬럼 수만큼을 뒤에서 떼어 자리를 정한다. 맞출 수 없으면 null.
         */
        Shape boundTo(int width) {
            if (projectionCount != TRAILING) return projectionCount == width ? this : null;
            int pivoted = pivotColumnIndexes().size();
            int base = width - pivoted;
            if (base <= 0) return null; // 편 컬럼만 남으면 행을 가를 식별 컬럼이 없다
            List<MeasureGroup> shifted = new ArrayList<>();
            for (MeasureGroup g : groups) {
                List<Integer> idx = new ArrayList<>();
                for (int i : g.columnIndexes()) idx.add(base + i);
                shifted.add(new MeasureGroup(g.measureKey(), g.measureLabel(), g.aggKind(), g.dimValues(), idx,
                        g.longForm()));
            }
            return new Shape(width, dim, shifted);
        }
    }

    private record PivotColumn(int index, Column dim, String dimValue, String measureKey,
                               String measureLabel, String aggKind, Expression longForm) {
        String dimColumn() {
            return dim.name();
        }
    }

    private PivotShape() {
    }

    static Optional<Shape> detect(String sql, Dialect dialect) {
        PassThrough.Block block = PassThrough.read(sql, dialect).orElse(null);
        if (block == null) return Optional.empty();
        Optional<Shape> declared = fromPivotClause(block.select(), dialect);
        if (declared.isPresent()) return declared;
        List<Expression> projections = block.projections();
        List<PivotColumn> pivots = new ArrayList<>();
        for (int i = 0; i < projections.size(); i++) {
            Expression projection = projections.get(i);
            if (PassThrough.isStar(projection)) return Optional.empty();
            PivotColumn pivot = asPivot(i, projection, dialect);
            if (pivot != null) pivots.add(pivot);
        }
        if (pivots.size() < 2) return Optional.empty();

        // 차원 컬럼은 하나여야 한다 — 두 차원이 섞여 있으면 어느 축으로 펼지 정할 수 없다.
        String dim = pivots.get(0).dimColumn();
        for (PivotColumn p : pivots) {
            if (!p.dimColumn().equalsIgnoreCase(dim)) return Optional.empty();
        }
        Map<String, List<PivotColumn>> byMeasure = new LinkedHashMap<>();
        for (PivotColumn p : pivots) {
            byMeasure.computeIfAbsent(p.aggKind() + "(" + p.measureKey() + ")", k -> new ArrayList<>()).add(p);
        }
        List<MeasureGroup> groups = new ArrayList<>();
        List<String> canonicalValues = null;
        for (List<PivotColumn> cols : byMeasure.values()) {
            if (cols.size() < 2) return Optional.empty();
            List<String> values = new ArrayList<>();
            List<Integer> indexes = new ArrayList<>();
            for (PivotColumn c : cols) {
                if (values.contains(c.dimValue())) return Optional.empty(); // 같은 값이 두 번이면 피벗이 아니다
                values.add(c.dimValue());
                indexes.add(c.index());
            }
            // 측정값이 여럿이면 차원 값 목록이 전부 같아야 한다 — 그래야 긴 형태의 한 행에 나란히 놓인다.
            if (canonicalValues == null) canonicalValues = values;
            else if (!canonicalValues.equals(values)) return Optional.empty();
            groups.add(new MeasureGroup(cols.get(0).measureKey(), cols.get(0).measureLabel(),
                    cols.get(0).aggKind(), values, indexes, cols.get(0).longForm()));
        }
        return Optional.of(new Shape(projections.size(), pivots.get(0).dim(), groups));
    }

    /**
     * 빈 칸을 0 으로 채운 피벗 투영이 둘 이상인가 — {@code SUM(CASE … ELSE 0 END)} 또는
     * {@code COALESCE(<피벗 집계>, 0)}. 판정은 바꾸지 않는다: 그 0 은 비교에서 한 행으로 남는다(0 은 행 없음과
     * 같지 않다). 경고를 달 자리를 찾을 뿐이다.
     */
    static boolean fillsEmptyCellsWithZero(String sql, Dialect dialect) {
        PassThrough.Block block = PassThrough.read(sql, dialect).orElse(null);
        if (block == null) return false;
        int filled = 0;
        List<Expression> projections = block.projections();
        for (int i = 0; i < projections.size(); i++) {
            Expression inner = PassThrough.unwrapAlias(projections.get(i));
            boolean zeroElse = inner instanceof AggFunc agg && agg.node("this") instanceof Case c
                    && isZero(c.node("default")) && asPivot(i, inner, dialect) != null;
            Expression wrapped = zeroFallbackOf(inner);
            boolean zeroFallback = wrapped != null && asPivot(i, wrapped, dialect) != null;
            if (zeroElse || zeroFallback) filled++;
        }
        return filled >= 2;
    }

    /**
     * 방언이 직접 주는 {@code PIVOT (AGG(m) FOR dim IN (v1, v2))}. 바깥이 그대로 읽는 자리여야 한다 —
     * 컬럼을 골라 오면 편 컬럼이 어디로 갔는지 SQL 만 보고는 모른다.
     */
    private static Optional<Shape> fromPivotClause(Select select, Dialect dialect) {
        From from = select.from();
        Expression source = from == null ? null : from.node("this");
        if (source == null || select.where() != null || !select.joins().isEmpty()
                || select.node("group") != null || select.isDistinct()) {
            return Optional.empty();
        }
        List<Expression> projections = select.projections();
        if (projections.size() != 1 || !PassThrough.isStar(projections.get(0))) return Optional.empty();
        List<Expression> pivots = source.list("pivots");
        if (pivots.size() != 1) return Optional.empty();
        Expression pivot = pivots.get(0);
        if (pivot.flag("unpivot")) return Optional.empty(); // 이미 긴 형태다 — 펼 것이 없다
        // 측정값이 여럿이면 방언마다 컬럼 이름·순서가 갈린다. 하나일 때만 읽는다.
        List<Expression> measures = pivot.list("expressions");
        if (measures.size() != 1 || !(PassThrough.unwrapAlias(measures.get(0)) instanceof AggFunc agg)) {
            return Optional.empty();
        }
        Expression measure = agg.node("this");
        List<Expression> fields = pivot.list("fields");
        if (measure == null || fields.size() != 1) return Optional.empty();
        if (!(fields.get(0).node("this") instanceof Column dim) || dim.name() == null) return Optional.empty();

        List<String> values = new ArrayList<>();
        List<Integer> indexes = new ArrayList<>();
        for (Expression item : fields.get(0).list("expressions")) {
            Expression value = item instanceof PivotAlias aliased ? aliased.node("this") : item;
            if (!(value instanceof Literal literal)) return Optional.empty();
            if (values.contains(literal.value())) return Optional.empty();
            indexes.add(values.size());
            values.add(literal.value());
        }
        if (values.size() < 2) return Optional.empty();
        MeasureGroup group = new MeasureGroup(ComparisonKey.of(measure, dialect), measure.sql(dialect),
                agg.kind().toUpperCase(Locale.ROOT), values, indexes, agg.copy());
        return Optional.of(new Shape(Shape.TRAILING, dim, List.of(group)));
    }

    private static PivotColumn asPivot(int index, Expression projection, Dialect dialect) {
        Expression inner = PassThrough.unwrapAlias(projection);
        Expression wrapped = zeroFallbackOf(inner);
        if (wrapped != null) inner = wrapped;
        if (inner instanceof Filter filter) return asFilteredPivot(index, filter, dialect);
        if (!(inner instanceof AggFunc agg)) return null;
        If branch = singleWhenCase(agg);
        if (branch == null || !(branch.node("this") instanceof EQ eq)) return null;
        Expression measure = branch.node("true");
        return measure == null ? null : pivotColumn(index, eq, agg, longForm(agg, measure), dialect);
    }

    /** {@code COALESCE(x, 0)}(방언별 같은 뜻의 함수 포함)의 {@code x}. 그 모양이 아니면 null. */
    private static Expression zeroFallbackOf(Expression e) {
        if (!(e instanceof Func f) || !(f instanceof Coalesce || RollupShape.isCoalesceLike(f))) return null;
        List<Expression> args = RollupShape.callArgs(f);
        return args.size() == 2 && isZero(args.get(1)) ? args.get(0) : null;
    }

    /** {@code AGG([DISTINCT] CASE WHEN d = 'v' THEN m END)} 의 세로 형태 {@code AGG([DISTINCT] m)} — 사본으로 짓는다. */
    private static Expression longForm(AggFunc agg, Expression measure) {
        Expression copy = agg.copy();
        if (copy.node("this") instanceof Distinct distinct) {
            distinct.set("expressions", List.of(measure.copy()));
        } else {
            copy.set("this", measure.copy());
        }
        return copy;
    }

    /**
     * {@code AGG([DISTINCT] CASE WHEN p THEN x [ELSE e] END)} 의 그 WHEN 가지 — searched CASE 에 WHEN 이 하나고
     * ELSE 가 없거나 {@link #skippedBy} 일 때만. 아니면 null.
     *
     * <p>{@link ConditionalColumnShape} 도 이것으로 읽는다 — 두 쪽이 같은 열을 조건 열로 봐야
     * {@link LabelPairing} 이 짝을 맞게 짓는다. 인식 규칙은 여기서만 고친다.
     */
    static If singleWhenCase(AggFunc agg) {
        Expression arg = agg.node("this");
        // COUNT(DISTINCT CASE WHEN dim = 'v' THEN x END) — 조건 안의 서로 다른 x 를 세는 것이라 긴 형태의
        // COUNT(DISTINCT x) GROUP BY dim 과 같은 값이다. DISTINCT 는 인자를 감싸는 노드로 온다.
        if (arg instanceof Distinct distinct && distinct.list("expressions").size() == 1) {
            arg = distinct.list("expressions").get(0);
        }
        if (!(arg instanceof Case caseExpr)) return null;
        if (caseExpr.node("this") != null) return null; // simple CASE 는 대상이 아니다
        List<Expression> ifs = caseExpr.list("ifs");
        if (ifs.size() != 1 || !(ifs.get(0) instanceof If branch)) return null;
        Expression otherwise = caseExpr.node("default");
        if (otherwise != null && !skippedBy(otherwise, agg)) return null;
        return branch;
    }

    /**
     * {@code AGG(m) FILTER (WHERE dim = 'v')}. CASE 형과 같은 값을 낸다 — 둘 다 조건 밖의 행을 NULL 로
     * 두고, 집계는 NULL 을 세지도 더하지도 않는다.
     */
    private static PivotColumn asFilteredPivot(int index, Filter filter, Dialect dialect) {
        if (!(filter.node("this") instanceof AggFunc agg)) return null;
        if (!(filter.node("expression") instanceof Where where)) return null;
        if (!(where.node("this") instanceof EQ eq)) return null;
        return pivotColumn(index, eq, agg, agg.copy(), dialect);
    }

    private static PivotColumn pivotColumn(int index, EQ condition, AggFunc agg, Expression longForm,
                                           Dialect dialect) {
        Column dim;
        Literal value;
        if (condition.left() instanceof Column c && condition.right() instanceof Literal l) {
            dim = c;
            value = l;
        } else if (condition.right() instanceof Column c && condition.left() instanceof Literal l) {
            dim = c;
            value = l;
        } else {
            return null;
        }
        // 측정식은 세로 형태의 인자에서 읽는다 — DISTINCT 가 그 안에 있어야 COUNT(x) 와 COUNT(DISTINCT x) 가 다른
        // 측정값이 되고, CASE 형과 FILTER 형이 같은 측정값이 된다.
        Expression measure = longForm.node("this");
        if (measure == null || dim.name() == null) return null;
        return new PivotColumn(index, dim, value.value(),
                ComparisonKey.of(measure, dialect), measure.sql(dialect),
                agg.kind().toUpperCase(Locale.ROOT), longForm);
    }

    /**
     * 걸러낸 자리의 값이 그 집계에서 없는 것과 같은가 — 이것이 성립해야 펴는 것이 무손실이다.
     *
     * <p>NULL 은 어느 집계에서도 빠진다. <b>0 은 합에서만 빠진다</b> — {@code COUNT} 는 0 도 한 건으로
     * 세고, {@code MIN}·{@code MAX} 는 0 을 후보에 넣고, {@code AVG} 는 분모에 넣는다. 그래서
     * {@code AVG(CASE WHEN 월='1' THEN 금액 ELSE 0 END)} 는 1월 평균이 아니라 0 이 섞인 평균이고,
     * 이것을 1월 평균으로 되접으면 정규화가 거짓인 표를 만든다.
     *
     * <p>함정: {@code MIN(… ELSE 0)} 은 값이 전부 양수면 모든 셀이 0 으로 찍혀, 0 이 든 pred 와
     * <b>거짓 통과</b>가 난다. 거짓 실패와 달리 아무도 보지 않는다.
     */
    private static boolean skippedBy(Expression otherwise, AggFunc agg) {
        if (otherwise instanceof Null) return true;
        return isZero(otherwise) && "SUM".equalsIgnoreCase(agg.kind());
    }

    private static boolean isZero(Expression e) {
        if (!(e instanceof Literal literal) || literal.isString()) return false;
        try {
            return Double.parseDouble(literal.value()) == 0d;
        } catch (NumberFormatException ex) {
            return false;
        }
    }
}
