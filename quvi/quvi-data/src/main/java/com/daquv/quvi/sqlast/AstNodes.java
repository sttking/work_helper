package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Cast;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Ordered;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.Values;
import com.daquv.quvi.sqlast.exp.With;

import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 투영·별칭·서브쿼리를 읽는 쪽이 공통으로 쓰는 벗기기와 이름 읽기.
 *
 * <p>여러 층(채점 정규화·roll-up 검사)이 같은 식을 같은 자리로 읽어야 판정끼리 어긋나지 않는다 — 층마다 복제하지 말고 여기를 쓴다.
 */
public final class AstNodes {

    private static final Pattern SET_OPERATION =
            Pattern.compile("(?i)(?<![\\w$#])(UNION|INTERSECT|EXCEPT|MINUS)(?![\\w$#])");

    private AstNodes() {
    }

    /**
     * 집합 연산(UNION·INTERSECT·EXCEPT·MINUS)이 든 문장인가. 낱말 경계로만 본다.
     *
     * <p>AST 가 아니라 본문 스캔인 이유: 이 판정은 <b>넘치게 맞아야</b> 하고(파생 테이블·CTE 안, 주석·리터럴 안의 우연한 일치까지
     * 걸리는 쪽이 파싱이 실패해 못 거르는 쪽보다 낫다), 파싱할 수 없는 문장에도 답해야 한다. 집합 연산의 헤더는 첫 갈래가 정하는데
     * 값은 모든 갈래에서 오므로, 결과 컬럼을 되짚어 판정하는 쪽(Masking·역매핑)이 같은 판정을 쓴다.
     */
    public static boolean hasSetOperation(String sql) {
        return sql != null && SET_OPERATION.matcher(sql).find();
    }

    /**
     * 이 트리가 <b>질의</b>인가 — SELECT·집합 연산·괄호 친 질의·VALUES 만 참이다. 쓰기·DDL node 와
     * {@code COMMIT} 처럼 이름 하나만 적힌 문장은 거짓이다.
     */
    public static boolean isQuery(Expression root) {
        return root instanceof Select || root instanceof SetOperation
                || root instanceof Subquery || root instanceof Values;
    }

    /** 별칭·괄호·캐스트를 벗긴 안쪽 식. 안이 빈 괄호면 null. */
    public static Expression unwrap(Expression e) {
        Expression at = e;
        while (at != null) {
            if (at instanceof Alias alias) at = alias.node("this");
            else if (at instanceof Paren paren) at = paren.node("this");
            else if (at instanceof Cast cast) at = cast.node("this");
            else return at;
        }
        return null;
    }

    /** 별칭·괄호·캐스트를 벗긴 컬럼 참조. 식을 거치거나 {@code t.*} 면 null. */
    public static Column columnOf(Expression e) {
        return unwrap(e) instanceof Column c && c.name() != null ? c : null;
    }

    /** 투영 하나의 출력 이름 — 별칭이 있으면 별칭, 컬럼이면 컬럼 이름, 그 밖은 null. */
    public static String outputName(Expression e) {
        if (e instanceof Alias alias) return alias.node("alias") instanceof Identifier id ? id.name() : null;
        return e instanceof Column column ? column.name() : null;
    }

    /** CTE·파생 테이블의 {@code alias} 자식에서 이름. 없으면 null. */
    public static String aliasName(Expression alias) {
        return alias != null && alias.node("this") instanceof Identifier id ? id.name() : null;
    }

    /** 그 SELECT 의 투영 중 출력 이름이 {@code name}(대소문자 무시)인 별칭 투영. 없으면 null — 별칭 없이 쓴 컬럼은 별칭이 아니다. */
    public static Alias projectionAlias(Select select, String name) {
        if (select == null || name == null) return null;
        for (Expression projection : select.projections()) {
            if (projection instanceof Alias alias && name.equalsIgnoreCase(outputName(alias))) return alias;
        }
        return null;
    }

    /**
     * 컬럼이 선 절 — 가장 가까운 SELECT 의 ORDER BY·GROUP BY·HAVING·QUALIFY 아래면 그 절 노드, 아니면 null. 같은 블록 투영의 별칭을
     * 부를 수 있는 절들이다. 그 이름을 실제로 별칭으로 푸는지는 절과 방언이 정한다 — 이 자리에서 판정하지 않는다.
     */
    public static Expression aliasableClauseOf(Column column) {
        Select select = column.findAncestor(Select.class).orElse(null);
        if (select == null) return null;
        Expression at = column;
        while (at.parent() != null && at.parent() != select) at = at.parent();
        if (at.parent() != select) return null;
        return at == select.node("order") || at == select.node("group") || at == select.node("having")
                || at == select.node("qualify") ? at : null;
    }

    /**
     * 한정자 없는 컬럼이 ORDER BY 의 단독 키로 같은 SELECT 의 별칭을 부르는가. 이때는 어느 방언이든 별칭이 입력 컬럼보다 먼저다.
     * GROUP BY·HAVING 과 ORDER BY 의 식 안은 그렇지 않다 — PostgreSQL·Oracle·MSSQL·MySQL 은 거기서 입력 컬럼을 먼저 본다.
     */
    public static boolean namesOrderByAlias(Column column) {
        if (column.name() == null || column.qualifier() != null) return false;
        if (!(column.parent() instanceof Ordered key) || key.node("this") != column) return false;
        Select select = column.findAncestor(Select.class).orElse(null);
        return select != null && aliasableClauseOf(column) == select.node("order")
                && projectionAlias(select, column.name()) != null;
    }

    /**
     * FROM 자리의 괄호가 질의(파생 테이블) 하나가 아니라 소스 묶음인가. 참이면 바로 안쪽({@code this})이 묶음의 첫 소스이고,
     * 이어진 조인은 그 첫 소스의 {@code joins} 다.
     *
     * <p>함정: 괄호를 다 벗겨 SELECT 인지만 보면 {@code ((SELECT 1) d JOIN t)} 가 파생 테이블 하나로 읽혀 {@code t} 가 사라진다 —
     * 조인이 벗겨 낸 안쪽 괄호에 실려 있다.
     */
    public static boolean groupsSources(Subquery source) {
        Expression at = source.node("this");
        while (at instanceof Subquery inner) {
            if (!inner.list("joins").isEmpty()) return true;
            at = inner.node("this");
        }
        return !(at instanceof Select || at instanceof SetOperation || at instanceof Values);
    }

    public static Expression unwrapSubquery(Expression e) {
        Expression at = e;
        while (at instanceof Subquery) at = at.node("this");
        return at;
    }

    /** 이 질의에 행 수를 제한하는 절이 직접 붙었는가. {@code WHERE ROWNUM <= n} 은 절이 아니라 조건이라 세지 않는다. */
    public static boolean hasRowLimitClause(Expression query) {
        return query.node("limit") != null || query.node("fetch") != null || query.node("top") != null
                || query.node("offset") != null || query.node("qualify") != null;
    }

    /**
     * 이 자리에서 보이는 CTE, 없으면 {@code null} — 그때 DB 는 같은 이름의 테이블을 읽는다. 이름은 방언이 가르는 대로 견준다.
     *
     * <p>CTE 는 자기를 정의한 질의 안에서만, 같은 WITH 에서는 뒤에 오는 정의에서만 보인다. 자기 본문에서는 재귀 항(집합 연산의
     * 첫 가지가 아닌 가지)에서만 보인다.
     */
    public static CTE visibleCte(Table table, Dialect dialect) {
        boolean recursiveMember = false;
        for (Expression node = table; node.parent() != null; node = node.parent()) {
            Expression parent = node.parent();
            if (parent instanceof With with) {
                List<Expression> definitions = with.list("expressions");
                int self = 0;
                while (definitions.get(self) != node) {
                    self++;
                }
                boolean seesItself = recursiveMember
                        && (with.flag("recursive") || dialect.recursiveCteWithoutKeyword());
                CTE found = lastNamed(definitions.subList(0, seesItself ? self + 1 : self), table.identifier(), dialect);
                if (found != null) {
                    return found;
                }
            } else if (parent.node("with") instanceof With with && with != node) {
                CTE found = lastNamed(with.list("expressions"), table.identifier(), dialect);
                if (found != null) {
                    return found;
                }
            }
            if (parent instanceof SetOperation operation) {
                recursiveMember |= operation.right() == node;
            } else if (!(parent instanceof Subquery || parent instanceof CTE)) {
                recursiveMember = false;
            }
        }
        return null;
    }

    private static CTE lastNamed(List<Expression> definitions, Identifier name, Dialect dialect) {
        CTE found = null;
        for (Expression definition : definitions) {
            if (definition.node("alias") instanceof TableAlias alias
                    && alias.node("this") instanceof Identifier id && namesSame(id, name, dialect)) {
                found = (CTE) definition;
            }
        }
        return found;
    }

    // 접어서만 같은 이름을 CTE 로 보면 WITH "SECRET" … FROM secret 이 읽는 물리 테이블 secret 이 판정 없이 통과한다.
    private static boolean namesSame(Identifier defined, Identifier written, Dialect dialect) {
        if (defined.name() == null || written.name() == null) {
            return false;
        }
        return dialect.namesDifferByCase() ? folded(defined, dialect).equals(folded(written, dialect))
                : defined.name().equalsIgnoreCase(written.name());
    }

    private static String folded(Identifier identifier, Dialect dialect) {
        if (identifier.quoted()) {
            return identifier.name();
        }
        return switch (dialect.unquotedFolding()) {
            case LOWER -> identifier.name().toLowerCase(Locale.ROOT);
            case UPPER -> identifier.name().toUpperCase(Locale.ROOT);
            case NONE -> identifier.name();
        };
    }
}
