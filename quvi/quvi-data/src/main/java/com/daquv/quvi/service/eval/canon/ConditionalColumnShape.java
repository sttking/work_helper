package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.ComparisonKey;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.AggFunc;
import com.daquv.quvi.sqlast.exp.Distinct;
import com.daquv.quvi.sqlast.exp.Filter;
import com.daquv.quvi.sqlast.exp.If;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Where;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

/**
 * 열마다 다른 조건으로 센 1행짜리 투영 — {@code AGG(CASE WHEN p THEN x END)}, {@code AGG(x) FILTER (WHERE p)},
 * 스칼라 서브쿼리 {@code (SELECT AGG(x) FROM t WHERE p)} 의 나열.
 *
 * <p>{@link PivotShape} 는 조건이 {@code 차원컬럼 = 리터럴} 이고 열마다 차원 컬럼이 같을 때만 읽는다. 구분마다
 * 다른 테이블·조건을 세는 결과는 그 조건이 없다 — 열을 가르는 것은 차원 값이 아니라 <b>조건과 소스 자체</b>다.
 * 그래서 여기서는 열마다 (소스, 조건, 집계 모양)을 읽어 두기만 하고, 라벨은 붙이지 않는다. 라벨은 상대 쪽
 * {@code UNION ALL} 가지가 선언한 것을 짝지어 가져온다({@link LabelPairing}) — 열 이름으로 짐작하지 않는다.
 *
 * <p>조건 열이 아닌 투영(키 컬럼·상수)은 그대로 둔다 — 세로로 세울 때 행마다 복제된다.
 */
final class ConditionalColumnShape {

    /**
     * @param sources    열이 읽는 소스 식별자 — 스칼라 서브쿼리의 FROM·JOIN 과, 조건 안 서브쿼리가 읽는 테이블.
     *                   CASE·FILTER 형은 바깥 FROM 을 쓰므로 조건 안에 서브쿼리가 없으면 비어 있다
     * @param conditions 열을 가르는 조건을 AND 로만 가른 비교용 정규형
     * @param measureKey 집계 모양 — 측정값이 여럿일 때 상대 자리에 맞추는 데만 쓴다
     */
    record Column(int index, Set<String> sources, Set<String> conditions, String measureKey) {
    }

    /** @param projectionCount 결과 폭 — 결과 헤더와 자리 대응을 확인하는 데 쓴다 */
    record Shape(int projectionCount, List<Column> columns) {
        List<Integer> columnIndexes() {
            List<Integer> out = new ArrayList<>(columns.size());
            for (Column c : columns) out.add(c.index());
            return out;
        }
    }

    private ConditionalColumnShape() {
    }

    static Optional<Shape> detect(String sql, Dialect dialect) {
        PassThrough.Block block = PassThrough.read(sql, dialect).orElse(null);
        if (block == null) return Optional.empty();
        List<Expression> projections = block.projections();
        List<Column> columns = new ArrayList<>();
        for (int i = 0; i < projections.size(); i++) {
            Expression e = projections.get(i);
            if (PassThrough.isStar(e)) return Optional.empty();
            Column column = asConditional(i, AstNodes.unwrap(e), dialect);
            if (column != null) columns.add(column);
        }
        if (columns.size() < 2) return Optional.empty();
        return Optional.of(new Shape(projections.size(), columns));
    }

    private static Column asConditional(int index, Expression e, Dialect dialect) {
        if (e instanceof Subquery subquery) return fromScalarSubquery(index, subquery, dialect);
        if (e instanceof Filter filter) {
            if (!(filter.node("this") instanceof AggFunc agg)) return null;
            if (!(filter.node("expression") instanceof Where where)) return null;
            return new Column(index, BranchLabelShape.referencedTables(where.node("this")),
                    conjuncts(where.node("this"), dialect), measureKey(agg, dialect));
        }
        if (!(e instanceof AggFunc agg)) return null;
        If branch = PivotShape.singleWhenCase(agg);
        if (branch == null) return null;
        Expression then = branch.node("true");
        if (branch.node("this") == null || then == null) return null;
        boolean distinct = agg.node("this") instanceof Distinct;
        return new Column(index, BranchLabelShape.referencedTables(branch.node("this")),
                conjuncts(branch.node("this"), dialect), measureKey(agg.kind(), distinct, then, dialect));
    }

    /** {@code (SELECT AGG(x) FROM t [JOIN …] WHERE p)} — 묶음도 중복 제거도 없이 집계 하나만 내는 서브쿼리. */
    private static Column fromScalarSubquery(int index, Subquery subquery, Dialect dialect) {
        if (!(AstNodes.unwrapSubquery(subquery) instanceof Select select)) return null;
        if (select.node("group") != null || select.isDistinct() || select.projections().size() != 1) return null;
        if (!(AstNodes.unwrap(select.projections().get(0)) instanceof AggFunc agg)) return null;
        if (select.from() == null) return null;
        BranchLabelShape.Declaration declaration = BranchLabelShape.declarationOf(select, dialect);
        if (declaration.sources().isEmpty()) return null;
        return new Column(index, declaration.sources(), declaration.conditions(), measureKey(agg, dialect));
    }

    private static Set<String> conjuncts(Expression condition, Dialect dialect) {
        return new LinkedHashSet<>(FilterShape.conjunctsOf(condition, dialect).keySet());
    }

    /** 집계 모양의 열쇠 — 종류·DISTINCT·인자. 집계가 아니면 식 자체의 정규형. */
    static String measureKey(Expression e, Dialect dialect) {
        Expression inner = AstNodes.unwrap(e);
        if (!(inner instanceof AggFunc agg)) return inner == null ? "" : ComparisonKey.of(inner, dialect);
        Expression arg = agg.node("this");
        boolean distinct = false;
        if (arg instanceof Distinct d && d.list("expressions").size() == 1) {
            arg = d.list("expressions").get(0);
            distinct = true;
        }
        return measureKey(agg.kind(), distinct, arg, dialect);
    }

    private static String measureKey(String kind, boolean distinct, Expression arg, Dialect dialect) {
        return kind.toUpperCase(Locale.ROOT) + "(" + (distinct ? "DISTINCT " : "")
                + (arg == null ? "*" : ComparisonKey.of(arg, dialect)) + ")";
    }
}
