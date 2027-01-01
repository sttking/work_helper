package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.ComparisonKey;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Where;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 구분마다 가지를 따로 쓴 {@code UNION ALL} — 가지의 상수 라벨이 차원이고, 가지의 FROM·WHERE 가 그 라벨이
 * 무엇을 셌는지의 선언이다.
 *
 * <p>은행 SQL 에 흔한 모양이다: 구분마다 다른 테이블·조건으로 센 값을 {@code SELECT '급여주거래', COUNT(…) …
 * UNION ALL SELECT '연금주거래', …} 로 쌓는다. {@link PivotShape} 가 읽는 (차원 컬럼 = 값) 삼중항이 여기엔
 * 없다 — 차원 값은 리터럴로, 차원의 뜻은 가지의 본문으로 선언돼 있다. 그래서 라벨과 함께 가지의 소스·조건을
 * 읽어 두고, 가로로 편 상대의 열과 짝짓는 열쇠로 쓴다({@link LabelPairing}).
 *
 * <p>두 모양을 읽는다. 최상위가 집합 연산인 것과, 집합 연산을 파생 테이블·CTE 로 감싸고 바깥이 그 라벨 열을
 * 키로 다시 묶는 것({@code SELECT g.구분, COUNT(DISTINCT g.id) FROM (… UNION ALL …) g GROUP BY g.구분}).
 * 후자에서 바깥 WHERE 는 모든 가지에 같이 걸리므로 가지의 선언이 아니다.
 *
 * <p>라벨 자리는 <b>모든 가지가 서로 다른 문자열 리터럴을 놓은 자리 하나</b>다. 모든 가지가 같은 리터럴을
 * 놓은 자리(기준일 상수 등)는 차원이 아니고, 그런 자리가 둘이면 어느 축인지 정할 수 없어 읽지 않는다.
 */
final class BranchLabelShape {

    /**
     * @param sources     가지가 읽는 소스의 식별자 — FROM·JOIN 의 것(테이블은 소문자 이름, 파생 테이블은 본문의
     *                    비교용 정규형)과 WHERE·ON 안 서브쿼리가 읽는 테이블
     * @param conditions  가지의 WHERE·JOIN ON 을 AND 로만 가른 조건의 비교용 정규형
     * @param measureKeys 측정값 자리마다의 집계 모양 — 측정값이 여럿일 때 상대 열을 자리에 맞추는 데만 쓴다
     */
    record Branch(String label, Set<String> sources, Set<String> conditions, List<String> measureKeys) {
    }

    /**
     * @param projectionCount 결과 폭 — 결과 헤더와 자리 대응을 확인하는 데 쓴다
     * @param labelColumn     결과에서 라벨이 실린 열
     * @param measureColumns  결과에서 측정값이 실린 열들(라벨도, 모든 가지에 같은 상수도 아닌 자리)
     */
    record Shape(int projectionCount, int labelColumn, List<Integer> measureColumns, List<Branch> branches) {
        List<String> labels() {
            List<String> out = new ArrayList<>(branches.size());
            for (Branch b : branches) out.add(b.label());
            return out;
        }
    }

    private BranchLabelShape() {
    }

    static Optional<Shape> detect(String sql, Dialect dialect) {
        if (sql == null || sql.isBlank()) return Optional.empty();
        Expression parsed;
        try {
            parsed = SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        Expression top = AstNodes.unwrapSubquery(parsed);
        if (top instanceof SetOperation set) return fromSetOperation(set, dialect);
        if (top instanceof Select select) return fromWrapped(select, dialect);
        return Optional.empty();
    }

    /** 최상위가 집합 연산 — 라벨도 측정값도 가지의 투영에 있다. */
    private static Optional<Shape> fromSetOperation(SetOperation set, Dialect dialect) {
        List<Select> leaves = leaves(set);
        if (leaves == null) return Optional.empty();
        int width = leaves.get(0).projections().size();
        Integer labelAt = labelPosition(leaves);
        if (labelAt == null) return Optional.empty();
        List<Integer> measureColumns = new ArrayList<>();
        for (int i = 0; i < width; i++) {
            if (i != labelAt && !sameLiteralEverywhere(leaves, i)) measureColumns.add(i);
        }
        if (measureColumns.isEmpty()) return Optional.empty();
        List<Branch> branches = new ArrayList<>();
        for (Select leaf : leaves) {
            List<String> keys = new ArrayList<>();
            for (int m : measureColumns) {
                keys.add(ConditionalColumnShape.measureKey(PassThrough.unwrapAlias(leaf.projections().get(m)), dialect));
            }
            branches.add(branch(leaf, labelAt, keys, dialect));
        }
        return Optional.of(new Shape(width, labelAt, measureColumns, branches));
    }

    /**
     * 집합 연산을 감싼 바깥 SELECT — 라벨은 가지의 투영에, 측정값은 바깥 투영에 있다. 바깥의 라벨 열은 이름으로
     * 가지의 라벨 자리와 잇는다(집합 연산의 열 이름은 첫 가지의 것이다).
     */
    private static Optional<Shape> fromWrapped(Select outer, Dialect dialect) {
        if (!outer.joins().isEmpty()) return Optional.empty();
        Map<String, Expression> ctes = PassThrough.visibleCtes(outer, Map.of());
        if (ctes == null) return Optional.empty();
        From from = outer.from();
        Expression source = from == null ? null : from.node("this");
        if (!(PassThrough.sourceBody(source, ctes) instanceof SetOperation set)) return Optional.empty();
        List<Select> leaves = leaves(set);
        if (leaves == null) return Optional.empty();
        Integer labelAt = labelPosition(leaves);
        if (labelAt == null) return Optional.empty();
        String labelName = AstNodes.outputName(leaves.get(0).projections().get(labelAt));
        if (labelName == null) return Optional.empty();

        List<Expression> projections = outer.projections();
        Integer labelColumn = null;
        List<Integer> measureColumns = new ArrayList<>();
        List<String> measureKeys = new ArrayList<>();
        for (int i = 0; i < projections.size(); i++) {
            Expression e = projections.get(i);
            if (PassThrough.isStar(e)) return Optional.empty();
            var column = AstNodes.columnOf(e);
            if (column != null && column.name().equalsIgnoreCase(labelName)) {
                if (labelColumn != null) return Optional.empty();
                labelColumn = i;
                continue;
            }
            Expression inner = PassThrough.unwrapAlias(e);
            if (inner instanceof Literal literal && literal.isString()) continue; // 상수 열 — 측정값이 아니다
            measureColumns.add(i);
            measureKeys.add(ConditionalColumnShape.measureKey(inner, dialect));
        }
        if (labelColumn == null || measureColumns.isEmpty()) return Optional.empty();
        List<Branch> branches = new ArrayList<>();
        for (Select leaf : leaves) branches.add(branch(leaf, labelAt, measureKeys, dialect));
        return Optional.of(new Shape(projections.size(), labelColumn, measureColumns, branches));
    }

    private static Branch branch(Select leaf, int labelAt, List<String> measureKeys, Dialect dialect) {
        Literal label = (Literal) PassThrough.unwrapAlias(leaf.projections().get(labelAt));
        Declaration declaration = declarationOf(leaf, dialect);
        return new Branch(label.value(), declaration.sources(), declaration.conditions(), List.copyOf(measureKeys));
    }

    record Declaration(Set<String> sources, Set<String> conditions) {
    }

    /**
     * SELECT 하나가 선언한 소스·조건. {@link LabelPairing} 은 가지와 조건 열을 이 두 집합으로 짝지으므로, 가지와
     * 스칼라 서브쿼리 열({@link ConditionalColumnShape})이 반드시 이것 하나로 읽어야 한다 — 한쪽만 읽는 범위를
     * 바꾸면 오류 없이 짝이 안 맞는다.
     */
    static Declaration declarationOf(Select select, Dialect dialect) {
        Set<String> sources = new LinkedHashSet<>();
        Set<String> conditions = new LinkedHashSet<>();
        From from = select.from();
        if (from != null) sources.add(identity(from.node("this"), dialect));
        for (Expression j : select.joins()) {
            Join join = (Join) j;
            sources.add(identity(join.target(), dialect));
            if (join.on() != null) {
                conditions.addAll(FilterShape.conjunctsOf(join.on(), dialect).keySet());
                sources.addAll(referencedTables(join.on()));
            }
        }
        Where where = select.where();
        if (where != null) {
            conditions.addAll(FilterShape.conjunctsOf(where.node("this"), dialect).keySet());
            sources.addAll(referencedTables(where.node("this")));
        }
        sources.remove(null);
        return new Declaration(sources, conditions);
    }

    /**
     * 조건식 안의 서브쿼리가 읽는 테이블 — {@code EDPS_CSN IN (SELECT … FROM 급여)} 의 {@code 급여} 도 그 가지가 읽는
     * 테이블이다. 구분을 가르는 테이블이 FROM 이 아니라 조건 안에 서는 모양이 흔해, 이것을 빼면 소스로 짝지을 것이
     * 없어진다.
     */
    static Set<String> referencedTables(Expression condition) {
        Set<String> out = new LinkedHashSet<>();
        if (condition == null) return out;
        for (Table table : condition.findAll(Table.class)) {
            if (table.name() != null) out.add(table.name().toLowerCase(Locale.ROOT));
        }
        return out;
    }

    /** 소스의 식별자 — 이름은 사람이 고른 것이지만 짝짓기의 열쇠로는 양쪽이 같은 이름을 쓰는지만 보면 된다. */
    private static String identity(Expression source, Dialect dialect) {
        if (source instanceof Table table && table.name() != null) return table.name().toLowerCase(Locale.ROOT);
        // 조건과 같은 열쇠로 접는다 — 본문을 그대로 덤프하면 한정자·대소문자만 다른 같은 파생 테이블이 짝을 잃는다.
        if (source instanceof Subquery subquery) {
            return "derived:" + ComparisonKey.of(AstNodes.unwrapSubquery(subquery), dialect);
        }
        return null;
    }

    /** 집합 연산의 잎을 왼쪽부터 — 잎이 하나라도 단일 SELECT 가 아니면 null. */
    private static List<Select> leaves(SetOperation set) {
        List<Select> out = new ArrayList<>();
        if (!collectLeaves(set, out)) return null;
        if (out.size() < 2) return null;
        int width = out.get(0).projections().size();
        for (Select leaf : out) {
            if (leaf.projections().size() != width) return null;
            for (Expression e : leaf.projections()) {
                if (PassThrough.isStar(e)) return null;
            }
        }
        return out;
    }

    private static boolean collectLeaves(Expression node, List<Select> out) {
        Expression at = AstNodes.unwrapSubquery(node);
        if (at instanceof SetOperation set) {
            return collectLeaves(set.left(), out) && collectLeaves(set.right(), out);
        }
        if (at instanceof Select select) {
            out.add(select);
            return true;
        }
        return false;
    }

    /** 모든 가지가 서로 다른 문자열 리터럴을 놓은 자리. 없거나 둘 이상이면 null. */
    private static Integer labelPosition(List<Select> leaves) {
        int width = leaves.get(0).projections().size();
        Integer found = null;
        for (int i = 0; i < width; i++) {
            Set<String> values = new LinkedHashSet<>();
            boolean allLiteral = true;
            for (Select leaf : leaves) {
                Expression e = PassThrough.unwrapAlias(leaf.projections().get(i));
                if (e instanceof Literal literal && literal.isString()) values.add(literal.value());
                else allLiteral = false;
            }
            if (!allLiteral || values.size() != leaves.size()) continue;
            if (found != null) return null;
            found = i;
        }
        return found;
    }

    private static boolean sameLiteralEverywhere(List<Select> leaves, int position) {
        String first = null;
        for (Select leaf : leaves) {
            Expression e = PassThrough.unwrapAlias(leaf.projections().get(position));
            if (!(e instanceof Literal literal)) return false;
            if (first == null) first = literal.value();
            else if (!first.equals(literal.value())) return false;
        }
        return true;
    }
}
