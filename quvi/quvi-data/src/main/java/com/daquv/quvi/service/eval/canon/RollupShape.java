package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.ComparisonKey;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.AggFunc;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Cast;
import com.daquv.quvi.sqlast.exp.Coalesce;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Cube;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.GroupingSets;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Null;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Rollup;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.Tuple;
import com.daquv.quvi.sqlast.exp.Where;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 합계행 — 묶음 단계를 하나 걷어낸 파생 행 — 을 SQL 에서 읽어낸다.
 *
 * <p>합계행이 있다는 것도, 결과 표의 어느 행이 그것인지도 <b>SQL 이 이미 선언한다</b>: 묶음절의
 * {@code ROLLUP}·{@code CUBE}·{@code GROUPING SETS}, 투영에 뽑은 {@code GROUPING(x)} 깃발, 키 자리를
 * 리터럴로 덮는 {@code COALESCE(k, '합계')}, 그리고 묶음 있는 가지와 같은 행을 읽으면서 묶음 없이 키 자리에
 * 리터럴을 놓은 {@code UNION ALL} 가지. 여기서 하는 일은 추측이 아니라 읽어내는 것이고, 못 읽으면 비어 있다.
 *
 * <p>⛔ 라벨 목록("합계"·"total"…)이나 "수치가 전부 0인 행" 같은 데이터 쪽 추측을 여기 더하지 않는다.
 * 지역코드 {@code 'ALL'}, 매출이 0 인 정당한 부서가 합계행으로 찍히고, 그 행이 <b>양쪽에서 빠진 채</b>
 * 비교된다 — pred 가 그 행을 틀리게 내도 통과한다. 선언을 못 읽으면 정규화하지 않는 것이 옳다.
 *
 * <p><b>함정</b>: {@code ROLLUP} 의 총계행은 키가 NULL 인 행인데, 데이터에 원래 NULL 키가 있으면 그
 * 행과 구분되지 않는다. 가려면 SQL 이 {@code GROUPING()} 을 뽑아야 하고, 그건 SQL 의 선택이다.
 */
final class RollupShape {

    /** 결과 행 하나가 합계행인지 가리는 표식 — 자리와 그 자리에서 볼 값. */
    sealed interface Marker {

        /**
         * 선언이 내는 묶음 단계 하나 — 그 단계가 걷어낸 키 자리가 <b>모두</b> NULL 이면 그 단계의 행이다.
         * 키 하나만 NULL 인 것으로 보면 선언이 만들 수 없는 NULL 모양의 데이터 행까지 빠진다
         * ({@code ROLLUP(a, b)} 는 b 를 두고 a 만 걷지 않는다).
         */
        record NullAt(List<Integer> columns) implements Marker {
        }

        /** {@code GROUPING(x)} 깃발이 0 이 아니면 그 축이 걷혔다. */
        record FlagAt(int column) implements Marker {
        }

        /** 키 자리를 덮은 리터럴 — {@code COALESCE(k, '합계')} 나 {@code UNION ALL} 가지의 상수. */
        record LiteralAt(int column, String value) implements Marker {
        }

        /** {@code UNION ALL} 가지가 키 자리에 놓은 숫자 — DB 가 낸 자릿수와 무관하게 값으로 견준다. */
        record NumberAt(int column, BigDecimal value) implements Marker {
        }

        /**
         * {@code UNION ALL} 가지 하나의 상수 키 전부 — <b>모두</b> 맞아야 그 가지의 행이다. 하나만 보면
         * {@code SELECT '서울', '소계', …} 가지가 서울의 상세 행까지 합계행으로 찍는다.
         */
        record AllOf(List<Marker> markers) implements Marker {
        }
    }

    /** @param declaration 사람이 읽을 근거 한 조각 — 판정 사유에 "무엇을 읽고 뺐나" 로 실린다 */
    record Shape(String declaration, List<Marker> markers) {

        boolean isSummary(Object[] row) {
            for (Marker marker : markers) {
                if (matches(marker, row)) return true;
            }
            return false;
        }

        private static boolean matches(Marker marker, Object[] row) {
            if (marker instanceof Marker.NullAt at) {
                for (int column : at.columns()) {
                    if (column >= row.length || row[column] != null) return false;
                }
                return true;
            }
            if (marker instanceof Marker.FlagAt at) {
                return at.column() < row.length && isNonZero(row[at.column()]);
            }
            if (marker instanceof Marker.AllOf all) {
                for (Marker each : all.markers()) {
                    if (!matches(each, row)) return false;
                }
                return true;
            }
            if (marker instanceof Marker.NumberAt at) {
                return at.column() < row.length && isSameNumber(at.value(), row[at.column()]);
            }
            Marker.LiteralAt at = (Marker.LiteralAt) marker;
            return at.column() < row.length && at.value().equals(String.valueOf(row[at.column()]));
        }

        private static boolean isSameNumber(BigDecimal expected, Object v) {
            if (v == null) return false;
            try {
                return expected.compareTo(new BigDecimal(v.toString().trim())) == 0;
            } catch (NumberFormatException e) {
                return false;
            }
        }

        private static boolean isNonZero(Object v) {
            return v instanceof Number n && n.doubleValue() != 0d
                    || v instanceof String s && !s.isBlank() && !"0".equals(s.trim());
        }
    }

    private RollupShape() {
    }

    static Optional<Shape> detect(String sql, Dialect dialect) {
        Optional<Shape> union = detectUnionBranch(sql, dialect);
        if (union.isPresent()) return union;

        PassThrough.Block block = PassThrough.read(sql, dialect).orElse(null);
        if (block == null) return Optional.empty();
        List<Expression> projections = block.projections();
        List<Marker> markers = new ArrayList<>();
        List<String> declarations = new ArrayList<>();

        // GROUPING(x) 를 뽑았으면 그 컬럼이 곧 깃발이다 — 가장 정확하므로 먼저 본다.
        Set<String> flaggedKeys = new LinkedHashSet<>();
        for (int i = 0; i < projections.size(); i++) {
            Expression projection = PassThrough.unwrapAlias(projections.get(i));
            if (groupingArgument(projection) != null) {
                markers.add(new Marker.FlagAt(i));
                for (Expression arg : callArgs((Func) projection)) flaggedKeys.add(ComparisonKey.of(arg, dialect));
                declarations.add("GROUPING() 깃발");
            }
        }
        Set<Set<String>> omittedSets = omittedKeySets(block.select(), dialect);
        Set<String> rolled = new LinkedHashSet<>();
        omittedSets.forEach(rolled::addAll);
        if (!rolled.isEmpty()) {
            declarations.add(groupingKeyword(block.select()));
            Set<String> coveredKeys = new LinkedHashSet<>();
            Map<String, List<Integer>> keyColumns = new LinkedHashMap<>();
            for (int i = 0; i < projections.size(); i++) {
                Expression projection = PassThrough.unwrapAlias(projections.get(i));
                Covering covering = coveringLiteral(projection, rolled, dialect);
                if (covering != null) {
                    markers.add(new Marker.LiteralAt(i, covering.literal()));
                    coveredKeys.add(covering.key());
                } else {
                    String key = ComparisonKey.of(projection, dialect);
                    if (rolled.contains(key)) keyColumns.computeIfAbsent(key, k -> new ArrayList<>()).add(i);
                }
            }
            Set<List<Integer>> patterns = new LinkedHashSet<>();
            for (Set<String> omitted : omittedSets) {
                // 걷힌 키 중 하나라도 깃발·리터럴이 덮으면 그 표식이 이 단계의 행을 정확히 가린다 —
                // NULL 모양까지 더하면 데이터에 원래 있던 NULL 키 행이 같이 빠진다.
                if (omitted.stream().anyMatch(k -> flaggedKeys.contains(k) || coveredKeys.contains(k))) continue;
                List<Integer> columns = new ArrayList<>();
                for (String key : omitted) columns.addAll(keyColumns.getOrDefault(key, List.of()));
                // 걷힌 키가 결과에 하나도 없으면 그 단계의 행은 가릴 길이 없다 — 빈 모양은 모든 행에 맞는다.
                if (columns.isEmpty()) continue;
                columns.sort(null);
                patterns.add(List.copyOf(columns));
            }
            for (List<Integer> columns : patterns) markers.add(new Marker.NullAt(columns));
        }
        if (markers.isEmpty()) return Optional.empty();
        return Optional.of(new Shape(String.join(" + ", new LinkedHashSet<>(declarations)), markers));
    }

    /**
     * {@code ... GROUP BY k UNION ALL SELECT '합계', SUM(x) FROM ...} — 손으로 쓴 리포트 SQL 에 흔하다.
     * 묶음이 있는 가지의 키 자리에 다른 가지가 놓은 상수들이 <b>한데 묶여</b> 합계행의 표식이 된다.
     */
    private static Optional<Shape> detectUnionBranch(String sql, Dialect dialect) {
        if (sql == null || sql.isBlank()) return Optional.empty();
        Expression parsed;
        try {
            parsed = SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        if (!(AstNodes.unwrapSubquery(parsed) instanceof SetOperation set)) return Optional.empty();
        if (!(AstNodes.unwrapSubquery(set.node("this")) instanceof Select left)) return Optional.empty();
        if (!(AstNodes.unwrapSubquery(set.node("expression")) instanceof Select right)) return Optional.empty();

        Select grouped = left.node("group") != null ? left : right.node("group") != null ? right : null;
        Select flat = grouped == left ? right : left;
        if (grouped == null || flat.node("group") != null) return Optional.empty();
        if (grouped.projections().size() != flat.projections().size()) return Optional.empty();

        List<Marker> constants = new ArrayList<>();
        Set<String> constantKeys = new LinkedHashSet<>();
        boolean labelled = false;
        for (int i = 0; i < flat.projections().size(); i++) {
            // 묶음 쪽에서 집계가 아닌 자리가 키 자리다. 그 자리에 상수를 놓았으면 그것이 라벨이다.
            Expression key = PassThrough.unwrapAlias(grouped.projections().get(i));
            if (!key.findAll(AggFunc.class).isEmpty()) continue;
            Expression label = PassThrough.unwrapAlias(flat.projections().get(i));
            if (isNullConstant(label, dialect) || label instanceof Literal) constantKeys.add(ComparisonKey.of(key, dialect));
            if (isNullConstant(label, dialect)) {
                constants.add(new Marker.NullAt(List.of(i)));
            } else if (label instanceof Literal literal) {
                // 묶음 쪽도 같은 상수를 놓은 자리는 모든 행이 같은 값이라 합계행을 가리지 못한다.
                if (ComparisonKey.of(key, dialect).equals(ComparisonKey.of(label, dialect))) continue;
                if (literal.isString()) {
                    constants.add(new Marker.LiteralAt(i, literal.value()));
                    labelled = true;
                } else {
                    constants.add(new Marker.NumberAt(i, new BigDecimal(literal.value())));
                }
            }
        }
        // NULL·숫자는 라벨이 있는 가지의 행을 좁힐 뿐이다 — 그것만으로는 데이터의 NULL·숫자 키와 구분되지 않는다.
        if (!labelled) return Optional.empty();
        if (!readsSameRows(grouped, flat, constantKeys, dialect)) return Optional.empty();
        List<Marker> markers = List.of(new Marker.AllOf(List.copyOf(constants)));
        return Optional.of(new Shape("UNION 가지의 상수 키", markers));
    }

    /**
     * 묶음 없는 가지가 묶음 있는 가지와 같은 행을 읽는가 — 아니면 그 행은 나머지 행으로 다시 만들 수 없어 합계행이 아니다.
     * 상수를 놓은 키를 한 값에 고정하는 조건({@code '서울', '소계' … WHERE 지역 = '서울'})만 더 있어도 된다.
     */
    private static boolean readsSameRows(Select grouped, Select flat, Set<String> constantKeys, Dialect dialect) {
        Expression detail = withoutSourceAliases(grouped);
        Expression total = withoutSourceAliases(flat);
        if (!sourceKey(detail, dialect).equals(sourceKey(total, dialect))) return false;
        Set<String> shared = conditions(detail, dialect).keySet();
        Map<String, Expression> extra = conditions(total, dialect);
        if (!extra.keySet().containsAll(shared)) return false;
        extra.keySet().removeAll(shared);
        return extra.values().stream().allMatch(e -> pinsKey(e, constantKeys, dialect));
    }

    private static Map<String, Expression> conditions(Expression select, Dialect dialect) {
        return FilterShape.conjunctsOf(select.node("where") instanceof Where where ? where.node("this") : null, dialect);
    }

    /** WHERE 말고 읽는 행을 정하는 절의 비교 키. {@code select} 에서 그 절을 떼어 간다 — 사본을 넘긴다. */
    private static String sourceKey(Expression select, Dialect dialect) {
        Select source = new Select();
        for (String clause : List.of("with", "from", "joins", "prewhere", "connect")) {
            source.set(clause, select.arg(clause));
        }
        return ComparisonKey.of(source, dialect);
    }

    /** 비교 키가 컬럼 한정자를 접으므로 소스의 별칭도 뗀 사본. 열 이름을 바꾸는 별칭({@code t(a, b)})은 남긴다. */
    private static Expression withoutSourceAliases(Select select) {
        Expression copy = select.copy();
        for (Expression node : copy.walk()) {
            if ((node instanceof Table || node instanceof Subquery) && node.node("alias") instanceof TableAlias alias
                    && alias.list("columns").isEmpty()) {
                node.set("alias", null);
            }
        }
        return copy;
    }

    private static boolean pinsKey(Expression condition, Set<String> keys, Dialect dialect) {
        if (!(condition instanceof EQ)) return false;
        Expression left = condition.node("this");
        Expression right = condition.node("expression");
        return keys.contains(ComparisonKey.of(left, dialect)) && right.findAll(Column.class).isEmpty()
                || keys.contains(ComparisonKey.of(right, dialect)) && left.findAll(Column.class).isEmpty();
    }

    /** Oracle 은 빈 문자열이 곧 NULL 이라 결과에 {@code ''} 가 아니라 NULL 로 온다. */
    private static boolean isNullConstant(Expression e, Dialect dialect) {
        if (e instanceof Cast cast) return cast.node("this") instanceof Null;
        return e instanceof Null || e instanceof Literal literal && literal.isString()
                && literal.value().isEmpty() && "oracle".equals(dialect.token());
    }

    /**
     * 선언이 내는 묶음 단계마다 걷어낸 키들 — 비교용 정규형으로. 묶음절의 원소끼리는 곱으로 엮인다
     * ({@code GROUP BY a, ROLLUP(b, c)} 는 (a,b,c)·(a,b)·(a)). 묶음절에 ROLLUP·CUBE·GROUPING SETS 가
     * 없거나 모든 단계가 키를 다 남기면 빈 집합.
     */
    private static Set<Set<String>> omittedKeySets(Select select, Dialect dialect) {
        Expression group = select.node("group");
        if (group == null) return Set.of();
        List<Expression> plain = group.list("expressions");
        List<Expression> rollups = group.list("rollup");
        List<Expression> cubes = group.list("cube");
        List<Expression> sets = group.list("grouping_sets");
        if (rollups.isEmpty() && cubes.isEmpty() && sets.isEmpty()) return Set.of();

        List<List<Set<String>>> factors = new ArrayList<>();
        // MySQL·MariaDB·구 T-SQL 의 `GROUP BY k WITH ROLLUP` 은 걷히는 축을 자기 안에 담지 않는다 —
        // Rollup node 가 비고 키는 GROUP BY 쪽에 남는다. 그때는 묶음 키 전부가 그 ROLLUP 의 축이다.
        boolean suffixRollup = rollups.stream().anyMatch(r -> r.list("expressions").isEmpty());
        if (!suffixRollup) {
            for (Expression key : plain) factors.add(List.of(groupingElement(key, dialect)));
        }
        for (Expression rollup : rollups) {
            List<Expression> axes = rollup.list("expressions");
            if (axes.isEmpty()) axes = plain;
            List<Set<String>> levels = new ArrayList<>();
            // ROLLUP 은 오른쪽 키부터 걷는다 — 남는 것은 늘 앞쪽 키들이다.
            for (int n = axes.size(); n >= 0; n--) {
                Set<String> kept = new LinkedHashSet<>();
                for (Expression axis : axes.subList(0, n)) kept.addAll(groupingElement(axis, dialect));
                levels.add(kept);
            }
            factors.add(levels);
        }
        for (Expression cube : cubes) {
            List<Expression> axes = cube.list("expressions");
            List<Set<String>> levels = new ArrayList<>();
            for (int mask = 0; mask < 1 << axes.size(); mask++) {
                Set<String> kept = new LinkedHashSet<>();
                for (int j = 0; j < axes.size(); j++) {
                    if ((mask & 1 << j) != 0) kept.addAll(groupingElement(axes.get(j), dialect));
                }
                levels.add(kept);
            }
            factors.add(levels);
        }
        for (Expression groupingSets : sets) {
            List<Set<String>> levels = new ArrayList<>();
            for (Expression item : groupingSets.list("expressions")) levels.add(groupingElement(item, dialect));
            factors.add(levels);
        }

        List<Set<String>> produced = List.of(Set.of());
        for (List<Set<String>> factor : factors) {
            List<Set<String>> next = new ArrayList<>();
            for (Set<String> left : produced) {
                for (Set<String> right : factor) {
                    Set<String> kept = new LinkedHashSet<>(left);
                    kept.addAll(right);
                    next.add(kept);
                }
            }
            produced = next;
        }
        Set<String> all = new LinkedHashSet<>();
        produced.forEach(all::addAll);
        Set<Set<String>> omitted = new LinkedHashSet<>();
        for (Set<String> kept : produced) {
            Set<String> gone = new LinkedHashSet<>(all);
            gone.removeAll(kept);
            if (!gone.isEmpty()) omitted.add(gone);
        }
        return omitted;
    }

    /** 묶음절 원소 하나가 묶는 키들 — {@code (a, b)} 는 둘, {@code ()} 는 없음. */
    private static Set<String> groupingElement(Expression element, Dialect dialect) {
        Set<String> keys = new LinkedHashSet<>();
        if (element instanceof Tuple tuple) {
            for (Expression inner : tuple.list("expressions")) keys.addAll(groupingElement(inner, dialect));
        } else if (element instanceof Paren paren) {
            keys.addAll(groupingElement(paren.node("this"), dialect));
        } else {
            keys.add(ComparisonKey.of(element, dialect));
        }
        return keys;
    }

    private static String groupingKeyword(Select select) {
        Expression group = select.node("group");
        if (group == null) return "GROUP BY";
        for (Expression node : group.walk()) {
            if (node instanceof Rollup) return "GROUP BY ROLLUP";
            if (node instanceof Cube) return "GROUP BY CUBE";
            if (node instanceof GroupingSets) return "GROUP BY GROUPING SETS";
        }
        return "GROUP BY";
    }

    private record Covering(String key, String literal) {
    }

    /**
     * 걷히는 키의 NULL 자리를 덮는 리터럴과 그 키 — {@code COALESCE(k,'합계')} 나
     * {@code CASE WHEN GROUPING(k)=1 THEN '합계' ELSE k END}. 없으면 null.
     */
    private static Covering coveringLiteral(Expression projection, Set<String> rolledKeys, Dialect dialect) {
        if (projection instanceof Func func && (func instanceof Coalesce || isCoalesceLike(func))) {
            List<Expression> args = callArgs(func);
            String key = args.isEmpty() ? null : ComparisonKey.of(args.get(0), dialect);
            if (args.size() == 2 && args.get(1) instanceof Literal literal && literal.isString()
                    && rolledKeys.contains(key)) {
                return new Covering(key, literal.value());
            }
            return null;
        }
        if (projection instanceof Case caseExpr) {
            List<Expression> ifs = caseExpr.list("ifs");
            if (ifs.size() != 1) return null;
            Expression branch = ifs.get(0);
            Expression grouped = groupingArgument(findGrouping(branch.node("this")));
            if (grouped == null) return null;
            Expression then = branch.node("true");
            return then instanceof Literal literal && literal.isString()
                    ? new Covering(ComparisonKey.of(grouped, dialect), literal.value()) : null;
        }
        return null;
    }

    static boolean isCoalesceLike(Func e) {
        if (!(e instanceof Anonymous anonymous)) return false;
        String name = anonymous.string("this");
        return name != null && COALESCE_NAMES.contains(name.toUpperCase(Locale.ROOT));
    }

    /** 방언별 NULL 대체 — 이름만 다르고 두 인자 형태의 뜻은 같다. */
    private static final Set<String> COALESCE_NAMES = Set.of("COALESCE", "IFNULL", "NVL", "ISNULL");

    /**
     * 함수 인자. {@link Func#arguments()} 를 쓰지 않는다 — 그쪽은 {@code this} 가 있으면 그것만 내서
     * {@code COALESCE(a,'x')} 의 둘째 인자를 잃고, {@code Anonymous} 는 {@code this} 가 함수 이름
     * 문자열이라 {@code node("this")} 에서 터진다.
     */
    static List<Expression> callArgs(Func func) {
        List<Expression> args = new ArrayList<>();
        if (func.args().get("this") instanceof Expression first) args.add(first);
        args.addAll(func.list("expressions"));
        return args;
    }

    private static Expression findGrouping(Expression e) {
        if (e == null) return null;
        for (Expression node : e.walk()) {
            if (groupingArgument(node) != null) return node;
        }
        return null;
    }

    /** {@code GROUPING(x)} 이면 그 인자, 아니면 null. 클래스로 승격되지 않아 이름으로 안다. */
    private static Expression groupingArgument(Expression e) {
        if (!(e instanceof Anonymous anonymous)) return null;
        String name = anonymous.string("this");
        if (name == null || !"GROUPING".equalsIgnoreCase(name)) return null;
        List<Expression> args = callArgs(anonymous);
        return args.isEmpty() ? null : args.get(0);
    }
}
