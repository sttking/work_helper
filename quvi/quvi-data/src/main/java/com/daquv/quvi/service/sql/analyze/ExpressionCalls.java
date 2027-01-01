package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Scope;
import com.daquv.quvi.sqlast.ScopeBuilder;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Between;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Exists;
import com.daquv.quvi.sqlast.exp.GT;
import com.daquv.quvi.sqlast.exp.GTE;
import com.daquv.quvi.sqlast.exp.Having;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.ILike;
import com.daquv.quvi.sqlast.exp.If;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.Is;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.LT;
import com.daquv.quvi.sqlast.exp.LTE;
import com.daquv.quvi.sqlast.exp.Like;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.NEQ;
import com.daquv.quvi.sqlast.exp.Neg;
import com.daquv.quvi.sqlast.exp.Not;
import com.daquv.quvi.sqlast.exp.NullSafeEQ;
import com.daquv.quvi.sqlast.exp.NullSafeNEQ;
import com.daquv.quvi.sqlast.exp.Or;
import com.daquv.quvi.sqlast.exp.Xor;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.RegexpILike;
import com.daquv.quvi.sqlast.exp.RegexpLike;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.Where;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * {@code EXPRESSION('name')} — 부를 수 있게 켠 expression 을 다른 SQL 이 이름으로 부르는 자리.
 *
 * <p>부를 수 있는 본문은 세 모양 중 하나다 — 값(SELECT 항목 하나), 조건(WHERE 술어 하나), 목록(리터럴을 쉼표로
 * 이은 것). 모양이 부르는 자리를 정한다: 목록은 {@code IN ( … )} 의 유일한 항목으로만, 조건은 WHERE·HAVING·ON·
 * CASE WHEN 의 조건 자리로만, 값은 조건 자리가 아닌 곳에만 선다.
 *
 * <p>함정: 한정한 호출({@code FIN.EXPRESSION(…)})은 고객 DB 의 같은 이름 함수다 — 건드리지 않는다. 그것이
 * 진짜 함수를 부를 유일한 길이다.
 */
public final class ExpressionCalls {

    public static final String FUNCTION = "EXPRESSION";

    /** 몇 겹까지 펴는가 — 부르는 SQL 의 호출이 1 겹, 그 본문 안의 호출이 2 겹이다. */
    public static final int MAX_DEPTH = 3;

    // 본문을 SELECT 항목 자리에 얹어 읽는다 — 세 모양이 모두 이 자리에서 읽히고, 위치가 본문 원문과 이만큼 어긋난다.
    static final String BODY_PREFIX = "SELECT ";

    private ExpressionCalls() {
    }

    public enum Shape { VALUE, CONDITION, LIST }

    /** @param problem 부를 수 없는 까닭. 모양이 정해지면 null */
    public record Classified(Shape shape, String problem) {

        static Classified of(Shape shape) {
            return new Classified(shape, null);
        }

        static Classified invalid(String problem) {
            return new Classified(null, problem);
        }

        public boolean valid() {
            return shape != null;
        }
    }

    /** SQL 안의 호출 하나. {@code name} 은 따옴표를 벗긴 값, 인자가 맞지 않으면 null 이다. */
    public record Call(Anonymous node, String name) {
    }

    public static boolean isCall(Expression node) {
        return node instanceof Anonymous call
                && call.string("this") != null
                && FUNCTION.equalsIgnoreCase(call.string("this"))
                && call.node("db") == null;
    }

    public static List<Call> find(Expression parsed) {
        List<Call> out = new ArrayList<>();
        for (Anonymous node : parsed.findAll(Anonymous.class)) {
            if (!isCall(node)) continue;
            List<Expression> args = node.list("expressions");
            String name = args.size() == 1 && args.get(0) instanceof Literal literal && literal.isString()
                    && literal.value() != null && !literal.value().isBlank() ? literal.value() : null;
            out.add(new Call(node, name));
        }
        return out;
    }

    /** 문장에 호출이 하나라도 있는가. 읽지 못하는 문장은 false 다 — 그 문장은 실행에서 따로 실패한다. */
    public static boolean calledIn(String sql, Dialect dialect) {
        if (sql == null || !sql.toUpperCase(Locale.ROOT).contains(FUNCTION)) return false;
        try {
            return !find(SqlAst.parseOne(sql, dialect)).isEmpty();
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** 본문의 이름들 — 저장 관문·참조 색인·cascade 가 쓴다. 읽지 못하면 빈 집합이다. */
    public static Set<String> calledNames(String body, Dialect dialect) {
        Set<String> names = new LinkedHashSet<>();
        Expression parsed = parseBody(body, dialect);
        if (parsed == null) return names;
        for (Call call : find(parsed)) {
            if (call.name() != null) names.add(call.name());
        }
        return names;
    }

    /** 본문 원문(주석 포함)을 SELECT 항목 자리에서 읽는다. 읽지 못하면 null. */
    static Expression parseBody(String body, Dialect dialect) {
        if (body == null || body.isBlank()) return null;
        try {
            return SqlAst.parseOne(BODY_PREFIX + body, dialect);
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static Classified classify(String body, Dialect dialect) {
        String stripped = ExprComments.strip(body);
        if (stripped == null || stripped.isBlank()) {
            return Classified.invalid("본문이 비어 있습니다.");
        }
        Expression parsed = parseBody(stripped, dialect);
        if (!(parsed instanceof Select select) || select.node("from") != null || select.node("where") != null
                || select.node("group") != null || select.node("having") != null || select.node("order") != null) {
            return Classified.invalid("값 하나, 조건 하나, 또는 리터럴 목록이어야 합니다 — 완성된 SELECT·JOIN 절·조각 일부는 부를 수 없습니다.");
        }
        List<Expression> items = select.list("expressions");
        if (items.isEmpty()) {
            return Classified.invalid("본문이 비어 있습니다.");
        }
        if (items.stream().allMatch(ExpressionCalls::isLiteral)) {
            boolean strings = items.stream().allMatch(item -> item instanceof Literal literal && literal.isString());
            boolean numbers = items.stream().noneMatch(item -> item instanceof Literal literal && literal.isString());
            if (!strings && !numbers) {
                return Classified.invalid("목록에 문자와 숫자가 섞여 있습니다 — 한 종류로만 씁니다.");
            }
            Set<String> seen = new LinkedHashSet<>();
            for (Expression item : items) {
                if (!seen.add(literalText(item))) {
                    return Classified.invalid("목록에 같은 값이 두 번 있습니다: " + literalText(item));
                }
            }
            return Classified.of(Shape.LIST);
        }
        if (items.size() > 1) {
            return Classified.invalid("항목이 둘 이상입니다 — 값 하나, 조건 하나, 또는 리터럴 목록이어야 합니다.");
        }
        Expression item = items.get(0);
        if (item instanceof Alias) {
            return Classified.invalid("본문에 별칭(AS …)을 붙이지 않습니다 — 별칭은 부르는 SQL 이 붙입니다.");
        }
        return Classified.of(isCondition(item) ? Shape.CONDITION : Shape.VALUE);
    }

    /**
     * 부를 수 있는 본문의 나머지 조건 — 모양 판정과 따로인 것. 모든 컬럼에 테이블 이름이 붙어 있어야 별칭으로
     * 바꿔 넣을 수 있다. 문제가 없으면 null.
     *
     * @param tableHasColumn 그 실테이블이 그 이름의 컬럼을 가졌는가. 모르는 테이블이면 false 여야 한다
     */
    public static String bindingProblem(String body, Dialect dialect, BiPredicate<Table, Identifier> tableHasColumn) {
        Expression parsed = parseBody(ExprComments.strip(body), dialect);
        if (parsed == null) return null;
        Map<Column, Scope> scopes = columnScopes(parsed, dialect);
        for (Column column : parsed.findAll(Column.class)) {
            if (column.name() == null) continue;
            String qualifier = column.node("table") instanceof Identifier id ? id.name() : null;
            if (qualifier == null) {
                if (column.findAncestor(Select.class).filter(s -> s != parsed).isPresent()
                        && ownedBySubquery(column, scopes.get(column), dialect, tableHasColumn)) continue;
                return "컬럼 " + column.name() + " 에 테이블 이름이 없습니다 — 부를 수 있는 본문은 모든 컬럼을 "
                        + "테이블.컬럼 으로 씁니다(부르는 SQL 의 별칭으로 바꿔 넣으려면 소속을 알아야 합니다).";
            }
        }
        return null;
    }

    /**
     * 서브쿼리 안의 무수식 컬럼이 그 서브쿼리의 것으로 정해지는가 — 소스가 하나뿐이고 그 소스에 그 컬럼이 있을 때다. 아니면 DB 가
     * 바깥으로 올라가며 찾아, 부르는 SQL 마다 다른 테이블의 같은 이름 컬럼에 붙는다.
     */
    private static boolean ownedBySubquery(Column column, Scope scope, Dialect dialect,
                                           BiPredicate<Table, Identifier> tableHasColumn) {
        if (dialect.isPseudoColumn(column) || AstNodes.namesOrderByAlias(column)) return true;
        if (scope == null || column.identifier() == null || !(scope.expression() instanceof Select select)
                || select.from() == null || !select.joins().isEmpty()) {
            return false;
        }
        Expression source = select.from().node("this");
        if (source == null || !source.list("joins").isEmpty()) return false;
        List<Expression> renamed = aliasColumns(source);
        if (!renamed.isEmpty()) return names(renamed, column.name());
        if (source instanceof Table table) {
            Object resolved = scope.sources().get(table.aliasOrName());
            return resolved instanceof Scope cte ? outputs(cte, column.name())
                    : resolved == table && tableHasColumn.test(table, column.identifier());
        }
        String alias = AstNodes.aliasName(source.node("alias"));
        return scope.sources().get(alias == null ? "" : alias) instanceof Scope derived
                && outputs(derived, column.name());
    }

    /** CTE·파생 테이블이 그 이름의 컬럼을 내는가. {@code *} 로 내는 것은 알 수 없어 false 다. */
    private static boolean outputs(Scope source, String name) {
        Expression query = source.expression();
        Expression holder = query.parent();
        while (holder instanceof Subquery) holder = holder.parent();
        if (holder instanceof CTE cte) {
            List<Expression> renamed = aliasColumns(cte);
            if (!renamed.isEmpty()) return names(renamed, name);
        }
        while (query instanceof SetOperation union) query = AstNodes.unwrapSubquery(union.left());
        return query instanceof Select select
                && select.projections().stream().anyMatch(p -> name.equalsIgnoreCase(AstNodes.outputName(p)));
    }

    /** {@code t(a, b)} 처럼 별칭이 새로 지은 컬럼 이름들. */
    private static List<Expression> aliasColumns(Expression source) {
        return source.node("alias") instanceof TableAlias alias ? alias.list("columns") : List.of();
    }

    private static boolean names(List<Expression> identifiers, String name) {
        return identifiers.stream().anyMatch(id -> id instanceof Identifier i && name.equalsIgnoreCase(i.name()));
    }

    /**
     * 무수식으로 쓴 이름이 이 semantic column 인가. semantic 이름은 글자 그대로만 맞춘다 — 이름 해소가 무수식 컬럼을 그렇게만
     * 물리 이름으로 바꾸므로, 접어서 받아 주면 바뀌지 않은 이름이 부르는 SQL 의 컬럼에 붙는다.
     *
     * @param semanticName 질의 표면에서 내려간 컬럼이면 null
     */
    public static boolean namesColumn(Identifier written, String semanticName, String physicalColumn) {
        String name = written.name();
        return name != null && (name.equals(semanticName)
                || (written.quoted() ? name.equals(physicalColumn) : name.equalsIgnoreCase(physicalColumn)));
    }

    /**
     * 펴는 쪽이 부르는 SQL 의 별칭으로 바꿔 넣을 본문의 테이블 한정자 — 부르는 SQL 의 FROM·JOIN 에 있어야 하는 것들이다.
     * 쓰인 그대로, 대소문자를 접어 한 번씩, 처음 나온 순서. 안쪽 {@code EXPRESSION()} 의 본문은 보지 않는다.
     */
    public static Set<String> boundQualifiers(String body, Dialect dialect) {
        Map<String, String> out = new LinkedHashMap<>();
        Expression parsed = parseBody(ExprComments.strip(body), dialect);
        if (parsed == null) return new LinkedHashSet<>();
        Map<Column, Scope> scopes = columnScopes(parsed, dialect);
        for (Column column : parsed.findAll(Column.class)) {
            if (!(column.node("table") instanceof Identifier qualifier) || qualifier.name() == null) continue;
            String folded = qualifier.name().toLowerCase(Locale.ROOT);
            if (!declaredInBody(scopes, column, folded)) {
                out.putIfAbsent(folded, qualifier.name());
            }
        }
        return new LinkedHashSet<>(out.values());
    }

    /** 컬럼 → 그 컬럼이 놓인 본문 안 질의 블록. 한정자 해소({@link #declaredInBody})의 입력이다. */
    static Map<Column, Scope> columnScopes(Expression parsed, Dialect dialect) {
        // Expression 의 equals 는 구조 비교라 같은 모양의 두 컬럼이 한 키로 합쳐진다 — 동일성으로 가른다.
        Map<Column, Scope> out = new IdentityHashMap<>();
        ScopeBuilder.build(parsed, dialect).ifPresent(root -> {
            for (Scope scope : root.traverse()) {
                for (Column column : scope.columns()) out.put(column, scope);
            }
        });
        return out;
    }

    /**
     * 컬럼의 한정자가 본문 안에서 세운 이름(서브쿼리의 FROM·JOIN 테이블·별칭, CTE)으로 해소되는가. 해소되면 본문 자신의
     * 것이라 바깥 별칭으로 바꾸지 않는다. 값·조건 본문의 최상위에는 FROM 이 없으므로 거기 놓인 컬럼의 한정자는 늘 바깥 것이다.
     */
    static boolean declaredInBody(Map<Column, Scope> scopes, Column column, String foldedQualifier) {
        // Scope#resolve 는 쓰인 그대로 찾지만 한정자는 대소문자를 접어 비교하므로 이름을 접어 가며 조상 chain 을 오른다.
        for (Scope at = scopes.get(column); at != null; at = at.parent().orElse(null)) {
            for (String name : at.sources().keySet()) {
                if (foldedQualifier.equals(name.toLowerCase(Locale.ROOT))) return true;
            }
        }
        return false;
    }

    /** 호출 자리가 본문 모양에 맞으면 null, 아니면 까닭. */
    public static String placementProblem(Anonymous call, Shape shape) {
        Expression parent = call.parent();
        if (shape == Shape.LIST) {
            if (parent instanceof In in && in.list("expressions").size() == 1 && in.list("expressions").get(0) == call) {
                return null;
            }
            return "목록이라 IN ( … ) 의 유일한 항목으로만 씁니다: 컬럼 IN (EXPRESSION('…')).";
        }
        boolean conditionSlot = isConditionSlot(call);
        if (shape == Shape.CONDITION) {
            return conditionSlot ? null
                    : "조건이라 WHERE · HAVING · JOIN ON · CASE WHEN 의 조건 자리에만 씁니다.";
        }
        return conditionSlot ? "값이라 조건 자리(WHERE · HAVING · ON · CASE WHEN)에 홀로 쓸 수 없습니다 — 비교식 안에 씁니다." : null;
    }

    private static boolean isConditionSlot(Expression node) {
        Expression at = node;
        Expression parent = at.parent();
        boolean logical = false;
        while (parent instanceof And || parent instanceof Or || parent instanceof Xor || parent instanceof Not
                || parent instanceof Paren) {
            logical |= !(parent instanceof Paren);
            at = parent;
            parent = at.parent();
        }
        if (parent instanceof Where || parent instanceof Having) return true;
        if (parent instanceof Join join && join.node("on") == at) return true;
        // 단순 CASE(CASE x WHEN …)의 WHEN 은 x 와 견줄 값이다 — 조건 자리는 피연산자 없는 CASE 의 WHEN 뿐이다.
        if (parent instanceof If branch && branch.node("this") == at
                && !(branch.parent() instanceof Case simple && simple.node("this") != null)) return true;
        // AND·OR·NOT 의 항은 그 연결자가 어디 놓였든 조건이다. 괄호만 거친 것은 자리를 바꾸지 않는다.
        return logical;
    }

    private static boolean isCondition(Expression node) {
        Expression at = node;
        while (at instanceof Paren paren && paren.node("this") != null) {
            at = paren.node("this");
        }
        return at instanceof EQ || at instanceof NEQ || at instanceof GT || at instanceof GTE
                || at instanceof LT || at instanceof LTE || at instanceof In || at instanceof Like
                || at instanceof ILike || at instanceof Between || at instanceof Is || at instanceof Exists
                || at instanceof And || at instanceof Or || at instanceof Xor || at instanceof Not || at instanceof NullSafeEQ
                || at instanceof NullSafeNEQ || at instanceof RegexpLike || at instanceof RegexpILike;
    }

    private static boolean isLiteral(Expression node) {
        return node instanceof Literal || node instanceof Neg neg && neg.node("this") instanceof Literal;
    }

    private static String literalText(Expression node) {
        if (node instanceof Literal literal) return (literal.isString() ? "'" : "") + literal.value()
                + (literal.isString() ? "'" : "");
        return "-" + ((Literal) node.node("this")).value();
    }
}
