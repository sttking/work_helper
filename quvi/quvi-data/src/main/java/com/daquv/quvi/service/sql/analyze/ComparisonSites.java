package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Scope;
import com.daquv.quvi.sqlast.ScopeBuilder;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Group;
import com.daquv.quvi.sqlast.exp.Having;
import com.daquv.quvi.sqlast.exp.ILike;
import com.daquv.quvi.sqlast.exp.If;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Like;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.NEQ;
import com.daquv.quvi.sqlast.exp.Not;
import com.daquv.quvi.sqlast.exp.NullSafeEQ;
import com.daquv.quvi.sqlast.exp.NullSafeNEQ;
import com.daquv.quvi.sqlast.exp.Or;
import com.daquv.quvi.sqlast.exp.Xor;
import com.daquv.quvi.sqlast.exp.Order;
import com.daquv.quvi.sqlast.exp.Ordered;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Where;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * <b>비교 자리</b> — {@code col = '01'} 처럼 컬럼과 문자열 리터럴이 맞붙은 곳. 암호화 감싸기와
 * 조건 값 Masking 이 읽는다.
 *
 * <p>뽑기({@link #extract})와 치환({@link #apply})이 <b>같은 순회 순서를 공유</b>한다.
 * {@code siteId} 는 그 순서로 매기는 번호라, 두 쪽이 갈리면 <b>엉뚱한 자리의 값이 바뀐다</b> —
 * 문법은 맞고 결과만 달라지므로 실행해 봐도 걸리지 않는다. 그래서 순회기가 하나다.
 *
 * <p><b>내보내는 {@code column.table} 은 SQL 에 적힌 별칭이 아니라 실제 소스 이름이다.</b>
 * 소비자가 그 자리의 소속(어느 테이블의 컬럼인가)을 판정하는 근거라 별칭으로는 판정할 수 없다.
 * 단정할 수 없으면 {@code null} 인데, 그것은 "main DB 다" 가 아니라 <b>"모른다"</b> 이고
 * 소비자는 그 둘을 구분해 미해석 자리의 값을 그대로 둔다.
 *
 * <p>소속 판정은 이름 해소에 얹는다 — FROM/JOIN 을 직접 훑으면 CTE 참조가 실테이블과 같은
 * 모양이라 CTE 이름이 실소스로 오인된다.
 */
public final class ComparisonSites {

    private ComparisonSites() {
    }

    /** @param table 실제 소스 이름. 단정할 수 없으면 {@code null} — "모른다" 는 뜻이다 */
    public record ColumnRef(String table, String column) {
    }

    /**
     * @param op {@code EQ} · {@code NEQ} · {@code LIKE} · {@code ILIKE} · {@code IN} ·
     *           {@code NULLSAFE_EQ} · {@code NULLSAFE_NEQ}. NULL-safe 쪽을 {@code EQ}/{@code NEQ}
     *           로 접지 않는다 — op 만 보는 소비자에게서 NULL 취급 차이가 사라진다
     * @param escape {@code LIKE}·{@code ILIKE} 의 {@code ESCAPE} 문자. 없으면 {@code null} —
     *               소비자가 패턴을 풀 때 이것을 빼면 {@code \_} 가 임의 한 글자로 읽힌다
     */
    public record Site(int siteId, ColumnRef column, String op, List<String> literals, String escape) {
        public Site {
            literals = literals == null ? List.of() : List.copyOf(literals);
        }

        public Site(int siteId, ColumnRef column, String op, List<String> literals) {
            this(siteId, column, op, literals, null);
        }
    }

    // -- 뽑기 ----------------------------------------------------------

    public static List<Site> extract(Expression parsed, Dialect dialect) {
        return extract(parsed, dialect, false);
    }

    /**
     * @param throughDerived 한정자가 파생 테이블·CTE 를 가리킬 때 값이 그대로 지나가는 자리면 안쪽
     *                       실테이블·컬럼까지 따라간다({@link ColumnOrigin}). 암호화 감싸기가 쓴다 — 테이블
     *                       자리가 인라인 뷰로 감싸여 있어도 바깥 조건의 소속을 정해야 한다.
     *                       {@code false} 면 실테이블에서 멈춘다(기존 소비자의 동작)
     */
    public static List<Site> extract(Expression parsed, Dialect dialect, boolean throughDerived) {
        List<Site> sites = new ArrayList<>();
        Map<Expression, Scope> scopes = scopeIndex(parsed, dialect);
        int[] counter = {0};
        walkAllSelects(parsed, (node, select) -> {
            Shape shape = classify(node);
            if (shape == null) {
                return;
            }
            ColumnRef ref = throughDerived
                    ? resolveOrigin(shape.qualifier(), shape.column(), select, scopes)
                    : new ColumnRef(resolveTable(shape.qualifier(), select, scopes), shape.column());
            sites.add(new Site(counter[0]++, ref, shape.op(), shape.literals(), shape.escape()));
        });
        return sites;
    }

    /**
     * {@link #extract} 가 자리로 센 비교 node — 같은 순회라 여기 없는 비교는 {@link #apply} 가 손대지 않는다.
     */
    public static Set<Expression> siteNodes(Expression parsed) {
        Set<Expression> nodes = Collections.newSetFromMap(new IdentityHashMap<>());
        walkAllSelects(parsed, (node, select) -> {
            if (classify(node) != null) {
                nodes.add(node);
            }
        });
        return nodes;
    }

    /**
     * {@code siteId} 가 가리키는 자리의 리터럴만 갈아 끼운다 — <b>그 자리 밖은 원문 그대로다</b>.
     * {@code LIKE}·{@code ILIKE} 자리는 바꾸지 않는다 — 패턴 자리에 값을 넣으면 그 값의 {@code _}·{@code %} 가
     * 와일드카드로 읽힌다.
     *
     * @return 하나라도 바꿨으면 {@code true}
     */
    public static boolean apply(Expression parsed, SqlRewrite rewrite,
                                Map<Integer, List<String>> byId, Dialect dialect) {
        if (byId == null || byId.isEmpty()) {
            return false;
        }
        boolean[] applied = {false};
        int[] counter = {0};
        walkAllSelects(parsed, (node, select) -> {
            if (classify(node) == null) {
                return;
            }
            List<String> replacements = byId.get(counter[0]++);
            if (replacements == null || replacements.isEmpty()) {
                return;
            }
            if (replaceLiterals(node, rewrite, replacements, dialect)) {
                applied[0] = true;
            }
        });
        return applied[0];
    }

    // -- 순회 ----------------------------------------------------------

    /**
     * 자리 번호를 매기는 <b>유일한</b> 순회기. 뽑기와 치환이 이것 하나를 공유해야 번호가 맞는다.
     *
     * <p>{@code visit} 은 (node, 그 node 가 속한 SELECT) 를 받는다 — 소속 판정의 기준이 그 블록이다.
     */
    private static void walkAllSelects(Expression parsed, BiConsumer<Expression, Select> visit) {
        for (Expression node : parsed.walk()) {
            if (node instanceof Select select) {
                walkOneSelect(select, child -> visit.accept(child, select));
            }
        }
    }

    /**
     * 한 SELECT 안의 순서: WHERE → HAVING → JOIN ON → searched CASE 훑기.
     * 안정적이기만 하면 되는 순서지만, <b>바꾸면 이미 발급된 번호가 어긋난다</b>.
     *
     * <p>서브쿼리로는 내려가지 않는다 — 그 안의 SELECT 는 바깥 순회가 따로 방문한다.
     */
    private static void walkOneSelect(Select select, Consumer<Expression> visit) {
        Where where = select.where();
        Expression wherePredicate = where == null ? null : where.node("this");
        walkPredicate(wherePredicate, visit);

        Having having = (Having) select.node("having");
        Expression havingPredicate = having == null ? null : having.node("this");
        walkPredicate(havingPredicate, visit);

        List<Expression> joins = select.joins();
        for (Expression node : joins) {
            walkPredicate(((Join) node).on(), visit);
        }

        for (Expression projection : select.projections()) {
            scanCaseWhens(projection, visit);
        }
        Group group = (Group) select.node("group");
        if (group != null) {
            for (Expression key : group.list("expressions")) {
                scanCaseWhens(key, visit);
            }
        }
        Order order = (Order) select.node("order");
        if (order != null) {
            for (Expression item : order.list("expressions")) {
                scanCaseWhens(item instanceof Ordered ordered ? ordered.node("this") : item, visit);
            }
        }
        scanCaseWhens(havingPredicate, visit);
        scanCaseWhens(wherePredicate, visit);
        for (Expression node : joins) {
            scanCaseWhens(((Join) node).on(), visit);
        }
    }

    /** AND·OR·XOR·NOT·괄호만 내려가고 나머지는 방문한다. */
    private static void walkPredicate(Expression node, Consumer<Expression> visit) {
        if (node == null || node instanceof Subquery) {
            return;
        }
        if (node instanceof And || node instanceof Or || node instanceof Xor) {
            walkPredicate(node.node("this"), visit);
            walkPredicate(node.node("expression"), visit);
            return;
        }
        if (node instanceof Not || node instanceof Paren) {
            walkPredicate(node.node("this"), visit);
            return;
        }
        visit.accept(node);
    }

    /**
     * searched CASE 의 조건만 대상이다. simple CASE 의 대상식은 아니지만, 그 가지 안에 든
     * searched CASE 는 다시 훑는다.
     */
    private static void scanCaseWhens(Expression node, Consumer<Expression> visit) {
        // EXISTS 는 Subquery 로 감싸이지 않은 맨몸 SELECT 를 든다 — 거기서 멈추지 않으면 안쪽 CASE 가
        // 바깥 SELECT 와 그 SELECT 자신의 순회에서 두 번 자리로 잡힌다.
        if (node == null || node instanceof Subquery || node instanceof Select) {
            return;
        }
        if (node instanceof Case caseExpression) {
            boolean searched = caseExpression.node("this") == null;
            for (Expression branch : caseExpression.list("ifs")) {
                If condition = (If) branch;
                if (searched) {
                    walkPredicate(condition.node("this"), visit);
                }
                scanCaseWhens(condition.node("true"), visit);
            }
            scanCaseWhens(caseExpression.node("default"), visit);
            return;
        }
        for (Expression child : node.children()) {
            scanCaseWhens(child, visit);
        }
    }

    // -- 판정 ----------------------------------------------------------

    private record Shape(String qualifier, String column, String op, List<String> literals, String escape) {
        Shape(String qualifier, String column, String op, List<String> literals) {
            this(qualifier, column, op, literals, null);
        }
    }

    /** 모양만 본다 — 여기서 내는 한정자는 SQL 에 적힌 그대로고, 실소스 환원은 호출자가 한다. */
    private static Shape classify(Expression node) {
        // LIKE 는 컬럼이 왼쪽일 때만 자리다. `'X' LIKE col` 은 컬럼이 패턴이라 등록 명칭과 비교되는
        // 값이 아니다.
        if (node instanceof Like || node instanceof ILike) {
            Column column = bareColumn(node.node("this"));
            if (column == null || !isStringLiteral(node.node("expression"))) {
                return null;
            }
            Expression escape = node.node("escape");
            if (escape != null && !isStringLiteral(escape)) {
                return null;  // 패턴을 풀 수 없다
            }
            return new Shape(column.qualifier(), column.name(), node instanceof ILike ? "ILIKE" : "LIKE",
                    List.of(((Literal) node.node("expression")).value()),
                    escape == null ? null : ((Literal) escape).value());
        }
        // NULL-safe 비교도 `(column op literal)` 단일 자리라 shape 가 같다. 빼 두면 뜻이 같은
        // `c <> 'X'` 는 매핑되고 `c IS DISTINCT FROM 'X'` 만 조용히 안 되어, 에러 없이 다른
        // 행이 나간다.
        if (node instanceof EQ || node instanceof NEQ
                || node instanceof NullSafeEQ || node instanceof NullSafeNEQ) {
            // col = 'X' 와 'X' = col 둘 다 받는다. 문자열 리터럴만 대상이다.
            Expression left = node.node("this");
            Expression right = node.node("expression");
            Column column = bareColumn(left);
            Expression literal = right;
            if (column == null || !isStringLiteral(literal)) {
                column = bareColumn(right);
                literal = left;
            }
            if (column == null || !isStringLiteral(literal)) {
                return null;
            }
            String op = node instanceof EQ ? "EQ"
                    : node instanceof NEQ ? "NEQ"
                    : node instanceof NullSafeEQ ? "NULLSAFE_EQ"
                    : "NULLSAFE_NEQ";
            return new Shape(column.qualifier(), column.name(), op, List.of(((Literal) literal).value()));
        }
        if (node instanceof In in) {
            Column column = bareColumn(in.node("this"));
            if (column == null || in.node("query") != null) {
                return null;  // IN (서브쿼리) 는 대상이 아니다
            }
            List<Expression> values = in.list("expressions");
            if (values.isEmpty()) {
                return null;
            }
            List<String> literals = new ArrayList<>();
            for (Expression value : values) {
                if (!(value instanceof Literal literal) || !literal.isString()) {
                    return null;  // 문자열이 아닌 것이 섞였다 — 대상이 아니다
                }
                literals.add(literal.value());
            }
            return new Shape(column.qualifier(), column.name(), "IN", literals);
        }
        return null;
    }

    // EXPRESSION('name') 은 값을 괄호로 싸서 편다 — 컬럼 쪽 괄호에서 멈추면 같은 식이 부를 때만 값 치환을 잃는다.
    private static Column bareColumn(Expression node) {
        return node != null && node.unnest() instanceof Column column ? column : null;
    }

    private static boolean isStringLiteral(Expression node) {
        return node instanceof Literal literal && literal.isString();
    }

    // -- 소속 ----------------------------------------------------------

    private static Map<Expression, Scope> scopeIndex(Expression parsed, Dialect dialect) {
        Map<Expression, Scope> index = new IdentityHashMap<>();
        ScopeBuilder.build(parsed, dialect).ifPresent(root -> {
            for (Scope scope : root.traverse()) {
                index.put(scope.expression(), scope);
            }
        });
        return index;
    }

    private static String resolveTable(String qualifier, Select select, Map<Expression, Scope> scopes) {
        Scope scope = scopes.get(select);
        if (scope == null) {
            return null;  // 이름 해소 자체가 안 됐다 — 전부 미해석
        }
        if (qualifier != null && !qualifier.isBlank()) {
            // 실테이블만 확정한다. CTE·파생은 본문으로 환원하지 않고, chain 밖 참조도 이
            // 블록에서는 단정할 수 없다.
            return scope.resolve(qualifier)
                    .filter(source -> source instanceof Table)
                    .map(source -> ((Table) source).name())
                    .orElse(null);
        }
        return scope.soleTable().map(Table::name).orElse(null);
    }

    /**
     * 파생 테이블을 지나 안쪽 실테이블의 컬럼으로 환원한다. 파생 테이블이 별칭을 붙여 내보냈으면
     * 컬럼 이름도 원본으로 바뀐다 — 바깥 이름으로 키를 찾으면 그 자리가 평문 컬럼으로 오인된다.
     * 단정할 수 없으면 소속만 비우고 이름은 SQL 에 적힌 그대로 둔다.
     */
    private static ColumnRef resolveOrigin(String qualifier, String column, Select select,
                                           Map<Expression, Scope> scopes) {
        Scope scope = scopes.get(select);
        ColumnOrigin.Origin origin = scope == null ? null : ColumnOrigin.of(scope, qualifier, column);
        return origin == null ? new ColumnRef(null, column) : new ColumnRef(origin.table(), origin.column());
    }

    // -- 치환 ----------------------------------------------------------

    /**
     * 리터럴 자리만 구간 편집으로 바꾼다. 트리를 다시 찍지 않으므로 <b>나머지 SQL 은 글자 그대로</b>다.
     */
    private static boolean replaceLiterals(Expression node, SqlRewrite rewrite, List<String> values,
                                           Dialect dialect) {
        if (node instanceof In in) {
            List<Expression> current = in.list("expressions");
            if (current.isEmpty() || !current.get(0).hasSpan()) {
                return false;
            }
            Expression first = current.get(0);
            Expression last = current.get(current.size() - 1);
            List<String> quoted = new ArrayList<>();
            for (String value : values) {
                quoted.add(dialect.stringLiteral(value));
            }
            // 목록 전체를 한 구간으로 갈아 끼운다 — 개수가 달라질 수 있다.
            rewrite.replaceRange(first.start(), last.end(), String.join(", ", quoted));
            return true;
        }
        if (node instanceof Like || node instanceof ILike) {
            return false;
        }
        Expression left = node.node("this");
        Expression right = node.node("expression");
        Expression target = isStringLiteral(left) ? left : isStringLiteral(right) ? right : null;
        if (target == null || !target.hasSpan()) {
            return false;
        }
        rewrite.replace(target, dialect.stringLiteral(values.get(0)));
        return true;
    }
}
