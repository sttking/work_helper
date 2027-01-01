package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Scope;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Lateral;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 컬럼이 실제로 읽는 실테이블 — 파생 테이블·CTE 를 <b>값이 그대로 지나가는 자리</b>만 따라 들어간다.
 *
 * <p>테이블 자리가 {@code (SELECT * FROM t WHERE 조건) a} 같은 인라인 뷰로 감싸이면, 바깥에서
 * {@code a.col} 을 읽는 SELECT 의 소스는 실테이블이 아니라 파생 테이블이 된다. 실테이블에서만 멈추는
 * 소속 판정은 거기서 "모른다" 가 되고, 암호화 컬럼은 <b>예외 없이</b> 복호화 목록에서 빠지거나
 * (암호문이 그대로 나감) 조건 감싸기에서 거부된다. 여기서는 그 안으로 들어가 본다.
 *
 * <p><b>따라가는 것은 값이 바뀌지 않는 자리뿐이다</b> — {@code *}·{@code t.*}, 컬럼 그대로, 컬럼에
 * 별칭만 붙인 것(컬럼 별칭 목록 {@code d(n)} 은 자리로 맞춘다). 함수·집계·CASE 를 거친 출력은
 * 원본 컬럼의 값이 아니므로 소속을 정하지 않는다.
 * 소스가 둘 이상인데 한정자가 없는 이름, {@code *} 가 둘 이상 펼쳐지는 자리, 집합 연산도 단정하지
 * 않는다 — 스키마 없이는 그 이름이 어느 쪽 것인지 모른다.
 */
public final class ColumnOrigin {

    /** 상호 참조하는 파생 테이블에서 끝나지 않는 것을 막는다. */
    private static final int MAX_DEPTH = 10;
    private static final Origin UNTRACED = new Origin(null, null);

    private ColumnOrigin() {
    }

    /**
     * FROM·JOIN 자리에 놓인 소스 하나.
     *
     * @param target  {@link Table}(실테이블) 또는 {@link Scope}(CTE·파생 테이블)
     * @param renamed 컬럼 별칭 목록({@code d(n)}·{@code WITH c(n) AS}) — 앞에서부터 자리로 이름을 바꾼다. 없으면
     *                비어 있고, 출력보다 짧으면 나머지 자리는 원래 이름이다
     */
    private record Source(Object target, List<String> renamed) {

        /** @param use 이 소스를 부른 테이블 자리 — CTE 는 정의와 부른 자리 양쪽에 목록이 붙을 수 있고 부른 쪽이 이긴다 */
        static Source of(Object target, Table use) {
            List<String> renamed = new ArrayList<>();
            if (use != null) {
                rename(renamed, use);
            }
            if (target instanceof Scope derived) {
                Expression at = derived.expression().parent();
                while (at instanceof Subquery) {
                    rename(renamed, at);
                    if (!at.list("joins").isEmpty()) {
                        break;  // 그 바깥 괄호의 목록은 묶은 조인 전체의 자리를 센다
                    }
                    at = at.parent();
                }
                if (at instanceof CTE) {
                    rename(renamed, at);
                }
            }
            return new Source(target, renamed);
        }

        private static void rename(List<String> renamed, Expression source) {
            if (source.node("alias") instanceof TableAlias alias) {
                List<Expression> columns = alias.list("columns");
                for (int i = renamed.size(); i < columns.size(); i++) {
                    renamed.add(((Identifier) columns.get(i)).name());
                }
            }
        }

        /** 별칭 목록이 정한 {@code column} 의 자리(0-based). 목록에 없으면 -1. */
        int position(String column) {
            for (int i = 0; i < renamed.size(); i++) {
                if (column.equalsIgnoreCase(renamed.get(i))) {
                    return i;
                }
            }
            return -1;
        }
    }

    /**
     * @param outputColumn {@code null} 이면 그 테이블의 <b>모든 컬럼</b>이 이름 그대로 나온다
     *                     ({@code sourceColumn} 도 {@code null})
     */
    public record StarOrigin(String table, String outputColumn, String sourceColumn) {
    }

    /** @param column 파생 테이블이 별칭을 붙여 내보냈으면 바깥에서 부른 이름과 다르다 */
    public record Origin(String table, String column) {
    }

    /** {@link Origin} 과 같은 판정인데 테이블을 적힌 자리째 준다 — 그 자리에 쓴 schema 까지 읽을 때. */
    record TableOrigin(Table table, String column) {
    }

    /**
     * @param qualifier 없으면 그 블록의 FROM·JOIN 자리가 하나일 때만 단정한다
     * @return 단정할 수 없으면 {@code null}
     */
    public static Origin of(Scope scope, String qualifier, String column) {
        return origin(scope, qualifier, column, 0);
    }

    /** @return {@link #of} 가 {@code null} 인 자리에서 {@code null} */
    static TableOrigin tableOf(Scope scope, String qualifier, String column) {
        return tableOrigin(scope, qualifier, column, 0);
    }

    /** 단정하지 못한 출력은 싣지 않는다 — 그 출력은 {@link #unsettledStar} 가 싣는다. */
    public static List<StarOrigin> star(Scope scope, String qualifier) {
        List<StarOrigin> out = new ArrayList<>();
        star(scope, qualifier, out, new ArrayList<>(), 0);
        return out;
    }

    /**
     * {@link #star} 가 단정하지 못해 뺀 출력(집합 연산이 내보내는 것, 컬럼 별칭 목록이 셀 수 없는 자리의 이름을 바꾼 것
     * 등)의 값이 올 수 있는 실테이블 컬럼 — 원소의 뜻은
     * {@link #candidates} 와 같다.
     */
    public static List<Origin> unsettledStar(Scope scope, String qualifier) {
        List<Origin> unsettled = new ArrayList<>();
        star(scope, qualifier, new ArrayList<>(), unsettled, 0);
        return unsettled;
    }

    /**
     * 값이 그대로 지나온 끝에서 <b>계산이 일어난 식</b>(집계·윈도·CASE 등) — 바깥이 이름만 집어 읽는
     * 지표의 정체다. 계산 없이 실테이블 컬럼에 닿거나 단정할 수 없으면 {@code null}.
     */
    public static Expression computed(Scope scope, String qualifier, String column) {
        return computed(scope, qualifier, column, 0);
    }

    /**
     * 그 이름의 값이 올 수 있는 실테이블 컬럼 전부 — {@link #of} 가 단정하지 않는 집합 연산도 가지마다 같은 자리를
     * 되짚는다. 가지에 {@code *} 가 섞여 자리를 셀 수 없으면 그 가지가 내보내는 것을 모두 싣는다. 소스가 둘 이상인데
     * 한정자가 없으면 그 이름을 내보낼 수 있는 소스마다 싣는다.
     *
     * @return {@code column} 이 {@code null} 이면 그 테이블의 어느 컬럼인지 모르고, {@code table} 까지 {@code null}
     *         이면 실테이블 컬럼으로 되짚지 못한 값(상수·계산식 등)이다
     */
    public static List<Origin> candidates(Scope scope, String qualifier, String column) {
        List<Origin> out = new ArrayList<>();
        candidates(scope, qualifier, column, out, new HashSet<>());
        return out;
    }

    /** {@code *}·{@code t.*} 가 내보내는 값이 올 수 있는 실테이블 컬럼 전부 — 원소의 뜻은 {@link #candidates} 와 같다. */
    public static List<Origin> starCandidates(Scope scope, String qualifier) {
        List<Origin> out = new ArrayList<>();
        starCandidates(scope, qualifier, out, new HashSet<>());
        return out;
    }

    /**
     * {@code USING} 이 맞춰보는 이름 하나의 양쪽 — 소스마다 그 이름의 값이 올 수 있는 실테이블 컬럼이고, 원소의 뜻은
     * {@link #candidates} 와 같다.
     *
     * @param apart 조건 없는 조인 앞의 소스들. 쉼표 조인이면 좌변이 아니고 MySQL 의 조건 없는 {@code JOIN} 이면 좌변인데
     *              트리가 둘을 가르지 않는다
     */
    public record UsingSides(List<List<Origin>> left, List<List<Origin>> right, List<List<Origin>> apart) {
    }

    /** @param scope {@code join} 이 놓인 블록 */
    public static UsingSides usingSides(Scope scope, Join join, String column) {
        List<Source> left = new ArrayList<>();
        List<Source> apart = new ArrayList<>();
        for (Expression node : joinsFromFirst(scope, join, left)) {
            if (node == join) {
                break;
            }
            Join before = (Join) node;
            if (before.arg("side") == null && before.arg("kind") == null && before.on() == null
                    && before.list("using").isEmpty()) {
                apart.addAll(left);
                left.clear();
            }
            collectSource(before.target(), scope, left);
        }
        List<Source> right = new ArrayList<>();
        collectSource(join.target(), scope, right);
        return new UsingSides(eachCandidates(left, column), eachCandidates(right, column),
                eachCandidates(apart, column));
    }

    /**
     * {@code NATURAL JOIN} 이 이름으로 맞춰볼 수 있는 값 전부 — 그 조인까지 놓인 소스들이 내보내는 실테이블 컬럼이고,
     * 원소의 뜻은 {@link #candidates} 와 같다. 쉼표 조인 앞의 소스도 싣는다({@link UsingSides#apart} 와 같은 까닭).
     *
     * @param scope {@code join} 이 놓인 블록
     */
    public static List<Origin> naturalCandidates(Scope scope, Join join) {
        List<Source> sources = new ArrayList<>();
        for (Expression node : joinsFromFirst(scope, join, sources)) {
            collectSource(((Join) node).target(), scope, sources);
            if (node == join) {
                break;
            }
        }
        List<Origin> out = new ArrayList<>();
        starCandidates(sources, out, new HashSet<>());
        return out;
    }

    /** {@code join} 이 속한 조인 묶음의 첫 소스를 {@code first} 에 담고, 그 묶음의 조인들을 놓인 순서대로 돌려준다. */
    private static List<Expression> joinsFromFirst(Scope scope, Join join, List<Source> first) {
        if (join.parent() instanceof Select select) {
            collectSource(select.from().node("this"), scope, first);
            return select.joins();
        }
        // 괄호로 묶은 조인 — 첫 소스가 안쪽 조인을 들고 있다
        Expression holder = join.parent();
        collectOwn(holder, scope, first);
        return holder.list("joins");
    }

    private static List<List<Origin>> eachCandidates(List<Source> sources, String column) {
        List<List<Origin>> out = new ArrayList<>();
        for (Source source : sources) {
            List<Origin> origins = new ArrayList<>();
            candidates(source, column, origins, new HashSet<>());
            out.add(origins);
        }
        return out;
    }

    /** 이 블록이 읽는 파생 테이블·CTE 층 중 SELECT DISTINCT 로 행이 접힌 것이 있는가. */
    public static boolean readsCollapsedLayer(Scope scope) {
        return readsCollapsedLayer(scope, 0);
    }

    private static boolean readsCollapsedLayer(Scope scope, int depth) {
        if (scope == null || depth > MAX_DEPTH) {
            return false;
        }
        for (Source source : fromSources(scope)) {
            if (source.target() instanceof Scope derived
                    && ((derived.expression() instanceof Select select && select.arg("distinct") != null)
                    || readsCollapsedLayer(derived, depth + 1))) {
                return true;
            }
        }
        return false;
    }

    private static Origin origin(Scope scope, String qualifier, String column, int depth) {
        TableOrigin origin = tableOrigin(scope, qualifier, column, depth);
        return origin == null ? null : new Origin(origin.table().name(), origin.column());
    }

    private static TableOrigin tableOrigin(Scope scope, String qualifier, String column, int depth) {
        Source source = sourceOf(scope, qualifier, column, depth);
        if (source == null) {
            return null;
        }
        if (source.target() instanceof Table table) {
            // 실테이블에 붙은 별칭 목록은 DDL 의 컬럼 순서를 따른다 — 원래 이름을 알 수 없다
            return table.name() == null || source.position(column) >= 0 ? null : new TableOrigin(table, column);
        }
        if (source.target() instanceof Scope derived) {
            Next next = next(derived, source.position(column), column);
            return next == null || next.computed() != null
                    ? null : tableOrigin(derived, next.qualifier(), next.column(), depth + 1);
        }
        return null;
    }

    private static Expression computed(Scope scope, String qualifier, String column, int depth) {
        Source source = sourceOf(scope, qualifier, column, depth);
        if (source == null || !(source.target() instanceof Scope derived)) {
            return null;
        }
        Next next = next(derived, source.position(column), column);
        if (next == null) {
            return null;
        }
        return next.computed() != null
                ? next.computed() : computed(derived, next.qualifier(), next.column(), depth + 1);
    }

    private static Source sourceOf(Scope scope, String qualifier, String column, int depth) {
        if (scope == null || column == null || depth > MAX_DEPTH) {
            return null;
        }
        List<Source> sources = sources(scope, qualifier);
        if (sources.size() > 1 && qualifier != null && !qualifier.isBlank()) {
            // 묶은 조인의 별칭으로 불렀다 — 그 이름을 낼 수 있는 소스가 하나면 그것이다.
            sources = sources.stream().filter(each -> mayExport(each, column)).toList();
        }
        return sources.size() == 1 ? sources.get(0) : null;
    }

    /** 한정자가 부른 소스 — 괄호로 묶은 조인의 별칭이면 묶인 소스 모두, 한정자가 없으면 그 블록의 소스 모두. */
    private static List<Source> sources(Scope scope, String qualifier) {
        if (qualifier == null || qualifier.isBlank()) {
            return fromSources(scope);
        }
        Source source = source(scope, qualifier);
        return source != null ? List.of(source) : groupedUnder(scope, qualifier);
    }

    private static List<Source> groupedUnder(Scope scope, String alias) {
        List<Source> out = new ArrayList<>();
        for (Scope at = scope; at != null && out.isEmpty(); at = at.parent().orElse(null)) {
            if (at.expression() instanceof Select select) {
                if (select.from() != null) {
                    collectGrouped(select.from().node("this"), alias, at, out);
                }
                for (Expression node : select.joins()) {
                    collectGrouped(((Join) node).target(), alias, at, out);
                }
            }
        }
        return out;
    }

    private static void collectGrouped(Expression node, String alias, Scope scope, List<Source> out) {
        if (node == null) {
            return;
        }
        if (node instanceof Subquery subquery && AstNodes.groupsSources(subquery)) {
            if (alias.equalsIgnoreCase(aliasName(subquery.node("alias")))) {
                collectOwn(subquery, scope, out);
                return;
            }
            collectGrouped(subquery.node("this"), alias, scope, out);
        }
        for (Expression join : node.list("joins")) {
            collectGrouped(((Join) join).target(), alias, scope, out);
        }
    }

    /**
     * 파생 테이블이 {@code column} 이라는 이름으로 내보내는 값의 다음 한 걸음.
     *
     * @param computed 컬럼 그대로가 아닌 식이면 그 식 — 값이 바뀌므로 거기서 멈춘다. 아니면 {@code null} 이고
     *                 {@code qualifier}·{@code column} 으로 한 층 더 내려간다
     */
    private record Next(Expression computed, String qualifier, String column) {
    }

    /** @param position 별칭 목록이 정한 자리. 목록에 없는 이름이면 -1 이고 {@code column} 으로 찾는다 */
    private static Next next(Scope derived, int position, String column) {
        if (!(derived.expression() instanceof Select select)) {
            return null;  // 집합 연산 — 가지마다 소속이 다를 수 있다
        }
        if (position >= 0) {
            List<Expression> projections = select.projections();
            return position < projections.size() && !starredThrough(projections, position)
                    ? step(projections.get(position)) : null;
        }
        Column star = null;
        int stars = 0;
        for (Expression projection : select.projections()) {
            if (projection instanceof Alias alias) {
                if (!column.equalsIgnoreCase(aliasName(alias.node("alias")))) {
                    continue;
                }
                return step(alias);
            }
            if (projection instanceof Star) {
                stars++;
                continue;
            }
            if (projection instanceof Column inner) {
                if (inner.node("this") instanceof Star) {
                    stars++;
                    star = inner;
                    continue;
                }
                if (column.equalsIgnoreCase(inner.name())) {
                    return step(inner);
                }
            }
        }
        if (stars != 1) {
            return null;  // 이름을 내보내지 않거나, 둘 이상의 별표 중 어디서 왔는지 모른다
        }
        return new Next(null, star == null ? null : star.qualifier(), column);
    }

    private static Next step(Expression projection) {
        Expression value = projection instanceof Alias alias ? alias.node("this") : projection;
        if (value instanceof Column inner) {
            return inner.node("this") instanceof Star ? null
                    : new Next(null, inner.qualifier(), inner.name());
        }
        return value == null ? null : new Next(value, null, null);
    }

    /** 그 자리까지 별표가 섞여 몇 번째 컬럼인지 셀 수 없는가. */
    private static boolean starredThrough(List<Expression> projections, int position) {
        return projections.stream().limit(position + 1L).anyMatch(ColumnOrigin::isStar);
    }

    /** @param seen 이미 들어간 (scope, 이름이나 자리) — 재귀 CTE 는 자기 몸통을 다시 읽는다 */
    private static void candidates(Scope scope, String qualifier, String column, List<Origin> out,
                                   Set<List<Object>> seen) {
        List<Source> sources = scope == null || column == null ? List.of() : sources(scope, qualifier);
        if (sources.size() > 1) {
            List<Source> exporting = sources.stream().filter(each -> mayExport(each, column)).toList();
            exporting.forEach(each -> candidates(each, column, out, seen));
            if (exporting.isEmpty()) {
                out.add(UNTRACED);
            }
            return;
        }
        candidates(sources.isEmpty() ? null : sources.get(0), column, out, seen);
    }

    private static void candidates(Source source, String column, List<Origin> out, Set<List<Object>> seen) {
        if (source != null && source.target() instanceof Table table && table.name() != null) {
            out.add(new Origin(table.name(), source.position(column) >= 0 ? null : column));
        } else if (source != null && source.target() instanceof Scope derived) {
            exported(derived, source.position(column), column, out, seen);
        } else {
            out.add(UNTRACED);
        }
    }

    /** 실테이블은 컬럼 목록을 모르므로 늘 그렇다고 본다. */
    private static boolean mayExport(Source source, String column) {
        return !(source.target() instanceof Scope derived) || !(derived.expression() instanceof Select select)
                || source.position(column) >= 0
                || select.projections().stream()
                        .anyMatch(each -> isStar(each) || column.equalsIgnoreCase(outputName(each)));
    }

    /**
     * 파생 테이블·CTE 가 {@code column} 이라는 이름으로 내보내는 값.
     *
     * @param listed 별칭 목록이 정한 자리. 목록에 없는 이름이면 -1
     */
    private static void exported(Scope derived, int listed, String column, List<Origin> out,
                                 Set<List<Object>> seen) {
        if (!seen.add(List.of(derived, listed >= 0 ? listed : column.toLowerCase(Locale.ROOT)))) {
            return;
        }
        if (listed < 0 && derived.expression() instanceof Select) {
            Next next = next(derived, listed, column);
            if (next != null && next.computed() == null) {
                candidates(derived, next.qualifier(), next.column(), out, seen);
            } else if (next != null || !throughEveryStar(derived, column, out, seen)) {
                out.add(UNTRACED);
            }
            return;
        }
        List<Scope> branches = new ArrayList<>();
        branches(derived, branches);
        // 집합 연산의 이름은 별칭 목록이나 첫 가지가 정하고, 뒤 가지의 값은 이름이 아니라 자리로 맞물린다.
        List<Expression> first = projections(branches.get(0));
        int position = Math.max(listed, 0);
        while (listed < 0 && position < first.size() && !isStar(first.get(position))
                && !column.equalsIgnoreCase(outputName(first.get(position)))) {
            position++;
        }
        boolean counted = listed >= 0 || position < first.size() && !isStar(first.get(position));
        for (Scope branch : branches) {
            List<Expression> projections = projections(branch);
            boolean starred = projections.stream().anyMatch(ColumnOrigin::isStar);
            if (counted) {
                if (starredThrough(projections, position)) {
                    everyExport(branch, out, seen);
                } else if (position < projections.size()) {
                    exportedBy(branch, projections.get(position), out, seen);
                } else {
                    out.add(UNTRACED);
                }
            } else if (position == first.size() || starred
                    || projections.stream().anyMatch(each -> column.equalsIgnoreCase(outputName(each)))) {
                // 첫 가지부터 별표라 자리를 못 센다 — 같은 모양의 테이블을 이어 붙인 것으로 보고 이름으로 찾는다
                exported(branch, -1, column, out, seen);
            } else {
                everyExport(branch, out, seen);
            }
        }
    }

    /**
     * 별표가 둘 이상이라 {@link #next} 가 하나로 정하지 못한 이름 — 별표마다 그 이름으로 내려간다.
     *
     * @return 별표가 둘 미만이면 아무것도 싣지 않고 {@code false}
     */
    private static boolean throughEveryStar(Scope derived, String column, List<Origin> out, Set<List<Object>> seen) {
        List<Expression> stars = projections(derived).stream().filter(ColumnOrigin::isStar).toList();
        if (stars.size() < 2) {
            return false;
        }
        for (Expression star : stars) {
            candidates(derived, star instanceof Column qualified ? qualified.qualifier() : null, column, out, seen);
        }
        return true;
    }

    private static void exportedBy(Scope scope, Expression projection, List<Origin> out, Set<List<Object>> seen) {
        Expression value = projection instanceof Alias alias ? alias.node("this") : projection;
        if (isStar(value)) {
            starCandidates(scope, value instanceof Column star ? star.qualifier() : null, out, seen);
        } else if (value instanceof Column column && column.name() != null) {
            candidates(scope, column.qualifier(), column.name(), out, seen);
        } else {
            out.add(UNTRACED);
        }
    }

    private static void everyExport(Scope derived, List<Origin> out, Set<List<Object>> seen) {
        if (!seen.add(List.of(derived))) {
            return;
        }
        List<Scope> branches = new ArrayList<>();
        branches(derived, branches);
        for (Scope branch : branches) {
            if (!(branch.expression() instanceof Select)) {
                out.add(UNTRACED);
            }
            for (Expression projection : projections(branch)) {
                exportedBy(branch, projection, out, seen);
            }
        }
    }

    private static void starCandidates(Scope scope, String qualifier, List<Origin> out, Set<List<Object>> seen) {
        if (scope == null) {
            return;
        }
        starCandidates(sources(scope, qualifier), out, seen);
    }

    private static void starCandidates(List<Source> sources, List<Origin> out, Set<List<Object>> seen) {
        for (Source source : sources) {
            if (source.target() instanceof Table table && table.name() != null) {
                out.add(new Origin(table.name(), null));
            } else if (source.target() instanceof Scope derived) {
                everyExport(derived, out, seen);
            }
        }
    }

    /** 집합 연산의 가지를 적힌 순서대로 편다 — 집합 연산이 아니면 자신 하나다. */
    private static void branches(Scope scope, List<Scope> out) {
        if (scope.expression() instanceof SetOperation) {
            // 앞쪽 자식은 이 집합 연산에 붙은 WITH 의 CTE 다 — 두 가지는 늘 마지막 둘이다.
            List<Scope> children = scope.children();
            branches(children.get(children.size() - 2), out);
            branches(children.get(children.size() - 1), out);
        } else {
            out.add(scope);
        }
    }

    private static List<Expression> projections(Scope scope) {
        return scope.expression() instanceof Select select ? select.projections() : List.of();
    }

    private static boolean isStar(Expression projection) {
        return projection instanceof Star
                || (projection instanceof Column column && column.node("this") instanceof Star);
    }

    private static String outputName(Expression projection) {
        if (projection instanceof Alias alias) {
            return aliasName(alias.node("alias"));
        }
        return projection instanceof Column column ? column.name() : null;
    }

    private static void star(Scope scope, String qualifier, List<StarOrigin> out, List<Origin> unsettled,
                             int depth) {
        if (scope == null || depth > MAX_DEPTH) {
            return;
        }
        for (Source source : sources(scope, qualifier)) {
            if (source.target() instanceof Table table) {
                if (table.name() == null) {
                    continue;
                }
                if (source.renamed().isEmpty()) {
                    out.add(new StarOrigin(table.name(), null, null));
                } else {
                    // 별칭 목록이 DDL 순서로 이름을 바꾼다 — 어느 컬럼이 어떤 이름으로 나가는지 모른다
                    unsettled.add(new Origin(table.name(), null));
                }
            } else if (source.target() instanceof Scope derived) {
                expandDerived(derived, source.renamed(), out, unsettled, depth + 1);
            }
        }
    }

    /** 바깥 {@code *} 가 파생 테이블을 펼칠 때 — 그 파생 테이블의 출력 하나하나를 되짚는다. */
    private static void expandDerived(Scope derived, List<String> renamed, List<StarOrigin> out,
                                      List<Origin> unsettled, int depth) {
        if (depth > MAX_DEPTH) {
            return;
        }
        if (!(derived.expression() instanceof Select select)) {
            everyExport(derived, unsettled, new HashSet<>());
            return;
        }
        List<Expression> projections = select.projections();
        int firstStar = 0;
        while (firstStar < projections.size() && !isStar(projections.get(firstStar))) {
            firstStar++;
        }
        // 별칭 목록이 별표가 펴는 칸까지 닿으면 그 뒤로는 어느 칸이 어떤 이름으로 나가는지 셀 수 없다
        int uncounted = firstStar < renamed.size() ? firstStar : projections.size();
        for (int position = 0; position < projections.size(); position++) {
            Expression projection = projections.get(position);
            if (position >= uncounted) {
                exportedBy(derived, projection, unsettled, new HashSet<>());
                continue;
            }
            if (projection instanceof Star) {
                star(derived, null, out, unsettled, depth);
                continue;
            }
            String output;
            Column inner;
            if (projection instanceof Alias alias && alias.node("this") instanceof Column column) {
                output = aliasName(alias.node("alias"));
                inner = column;
            } else if (projection instanceof Column column) {
                output = column.name();
                inner = column;
            } else {
                continue;
            }
            if (inner.node("this") instanceof Star) {
                if (!(projection instanceof Alias)) {
                    star(derived, inner.qualifier(), out, unsettled, depth);
                }
                continue;
            }
            if (position < renamed.size() && !starredThrough(projections, position)) {
                output = renamed.get(position);
            }
            Origin origin = origin(derived, inner.qualifier(), inner.name(), depth);
            if (origin == null) {
                candidates(derived, inner.qualifier(), inner.name(), unsettled, new HashSet<>());
            } else if (output != null) {
                out.add(new StarOrigin(origin.table(), output, origin.column()));
            }
        }
    }

    /**
     * 한정자 → 소스. 조상 chain 까지 본다(상관 서브쿼리). 표기 대소문자가 달라도 같은 이름이다 —
     * 인용하지 않은 별칭은 DB 가 접는다.
     */
    private static Source source(Scope scope, String qualifier) {
        Source folded = null;
        for (Scope at = scope; at != null; at = at.parent().orElse(null)) {
            for (Map.Entry<String, Object> entry : at.sources().entrySet()) {
                if (qualifier.equals(entry.getKey())) {
                    return Source.of(entry.getValue(), tableNamed(at, entry.getKey()));
                }
                if (folded == null && qualifier.equalsIgnoreCase(entry.getKey())) {
                    folded = Source.of(entry.getValue(), tableNamed(at, entry.getKey()));
                }
            }
        }
        return folded;
    }

    private static Table tableNamed(Scope scope, String name) {
        for (Table table : scope.tables()) {
            if (name.equals(table.aliasOrName())) {
                return table;
            }
        }
        return null;
    }

    /**
     * 이 블록의 FROM·JOIN 에 실제로 놓인 소스, 놓인 순서대로.
     *
     * <p>{@link Scope#sources()} 를 그대로 세지 않는 이유: 보이는 CTE 는 FROM 에 없어도 모든 블록의
     * 소스로 심긴다. 그걸 세면 {@code WITH} 가 하나라도 있는 질의에서 "소스가 하나" 가 성립하지 않는다.
     */
    private static List<Source> fromSources(Scope scope) {
        List<Source> out = new ArrayList<>();
        if (!(scope.expression() instanceof Select select)) {
            return out;
        }
        From from = select.from();
        if (from != null) {
            collectSource(from.node("this"), scope, out);
        }
        for (Expression node : select.joins()) {
            collectSource(((Join) node).target(), scope, out);
        }
        return out;
    }

    private static Source tableSource(Table table, Scope scope) {
        Object source = scope.sources().get(table.aliasOrName());
        return Source.of(source != null ? source : table, table);
    }

    /** 별칭 없는 파생 테이블 — 소스 이름이 모두 빈 문자열이라 둘 이상이면 이름으로는 마지막 것만 찾힌다. */
    private static Scope unnamed(Subquery subquery, Scope scope) {
        Expression body = subquery;
        while (body instanceof Subquery) {
            body = body.node("this");
        }
        for (Scope child : scope.children()) {
            if (child.expression() == body) {
                return child;
            }
        }
        return null;
    }

    private static void collectSource(Expression node, Scope scope, List<Source> out) {
        if (node == null) {
            return;
        }
        collectOwn(node, scope, out);
        for (Expression join : node.list("joins")) {
            collectSource(((Join) join).target(), scope, out);
        }
    }

    /** {@code node} 에 이어진 조인은 뺀, 그 자리만의 소스. */
    private static void collectOwn(Expression node, Scope scope, List<Source> out) {
        if (node instanceof Table table) {
            out.add(tableSource(table, scope));
            return;
        }
        if (node instanceof Lateral lateral) {
            // 질의만 센다 — LATERAL VIEW·테이블 함수는 값을 펴는 식이라 실테이블 컬럼을 내보내지 않는다. 세면
            // 테이블 하나에 붙여 쓴 한정자 없는 이름까지 소속을 잃는다.
            if (lateral.node("this") instanceof Subquery subquery) {
                collectSource(subquery, scope, out);
            }
            return;
        }
        if (node instanceof Subquery subquery) {
            if (AstNodes.groupsSources(subquery)) {
                // (a JOIN b) 묶음 — 질의가 아니라 소스들이다. 등록 규칙(ScopeBuilder)과 같은 갈래.
                collectSource(subquery.node("this"), scope, out);
                return;
            }
            String name = aliasName(subquery.node("alias"));
            Object source = name != null ? scope.sources().get(name) : unnamed(subquery, scope);
            if (source != null) {
                out.add(Source.of(source, null));
            }
        }
    }

    private static String aliasName(Expression alias) {
        if (alias instanceof Identifier identifier) {
            return identifier.name();
        }
        if (alias instanceof TableAlias tableAlias && tableAlias.node("this") instanceof Identifier identifier) {
            return identifier.name();
        }
        return null;
    }
}
