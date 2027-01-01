package com.daquv.quvi.sqlast;

import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Lateral;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.Values;
import com.daquv.quvi.sqlast.exp.With;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * AST → {@link Scope} 트리.
 *
 * <p><b>실패가 정상 경로다.</b> 질의가 아닌 것(DML·DDL·식 하나)이 들어오면 {@code empty} 를
 * 돌려준다 — 예외가 아니다. 호출자는 AST-walk 폴백을 갖는다.
 */
public final class ScopeBuilder {

    /** 보이는 CTE — 소스로는 쓰인 이름 그대로 심고, 찾기는 방언이 접은 이름으로 한다. */
    private record VisibleCte(String name, Scope scope) {
    }

    private final Dialect dialect;

    private ScopeBuilder(Dialect dialect) {
        this.dialect = dialect;
    }

    /** @param dialect {@code root} 를 읽은 방언 — 인용하지 않은 이름을 접는 규칙이 CTE 와 실테이블을 가른다 */
    public static Optional<Scope> build(Expression root, Dialect dialect) {
        // 최상위의 괄호는 벗기지 않는다 — `(SELECT …) ORDER BY x` 처럼 괄호 밖에 절이 붙을 수
        // 있고, 그 절은 안쪽 SELECT 의 것이 아니다. FROM 자리의 괄호는 이야기가 다르다(그쪽은
        // 파생 테이블이라 안쪽이 곧 그 소스다).
        if (!isQuery(root)) {
            return Optional.empty();
        }
        // 파서는 CTE 본문도 문장으로 읽어 `WITH a AS (1 + 1)` 의 본문을 식 하나로 받는다. 그 본문에
        // 빈 scope 를 주면 식 안의 서브쿼리가 읽는 테이블이 어느 scope 에도 실리지 않는다 — 루트가
        // 질의가 아닌 것과 같이 다룬다.
        for (CTE cte : root.findAll(CTE.class)) {
            if (!isCteBody(unwrap(cte.node("this")))) {
                return Optional.empty();
            }
        }
        return Optional.of(new ScopeBuilder(dialect).scopeOf(root, null, Map.of()));
    }

    private static boolean isCteBody(Expression body) {
        return body instanceof Select || body instanceof SetOperation || body instanceof Values;
    }

    private static boolean isQuery(Expression node) {
        return node instanceof Select || node instanceof SetOperation
                || (node instanceof Subquery && isQuery(unwrap(node)));
    }

    private static Expression unwrap(Expression node) {
        Expression at = node;
        while (at instanceof Subquery) {
            at = at.node("this");
        }
        return at;
    }

    /**
     * @param visibleCtes 여기서 보이는 CTE — 방언이 접은 이름 → 그 CTE. <b>안쪽 블록까지 따라 내려간다</b> —
     *                    루트에서 선언한 CTE 를 서브쿼리 안에서 {@code FROM revenue} 로 참조하는
     *                    것이 흔하고, 그 자리를 실테이블로 읽으면 CTE 이름이 실소스 목록에 새어
     *                    나간다(이 클래스가 존재하는 바로 그 오인이다).
     */
    private Scope scopeOf(Expression query, Scope parent, Map<String, VisibleCte> visibleCtes) {
        return fill(new Scope(query, parent), query, visibleCtes);
    }

    /**
     * scope 객체를 <b>몸통보다 먼저</b> 만들 수 있게 갈라 둔 자리다 — 재귀 CTE 는 자기 이름이
     * 자기 몸통 안에서 보여야 하고, 그러려면 그 scope 이 몸통을 세우기 전에 존재해야 한다.
     */
    private Scope fill(Scope scope, Expression query, Map<String, VisibleCte> visibleCtes) {
        // 보이는 CTE 는 FROM 에 나오지 않아도 이 블록의 소스다 — 이름이 여기서 해소된다.
        // 집합 연산·괄호 질의 node 에도 심는다: 가지 어느 쪽이든 그 이름을 쓸 수 있다.
        visibleCtes.values().forEach(cte -> scope.addSource(cte.name(), cte.scope()));
        // WITH 는 SELECT 만의 것이 아니다 — `WITH a AS (…) SELECT 1 UNION SELECT 2` 의 WITH 는
        // 집합 연산에 붙는다. SELECT 만 보면 그 CTE 가 통째로 사라진다.
        Map<String, VisibleCte> ctes = registerCtes(query, scope, visibleCtes);
        if (query instanceof SetOperation setOperation) {
            // 집합 연산 자체는 이름을 갖지 않는다 — 양쪽 가지가 각자의 scope 다.
            scope.addChild(scopeOf(unwrap(setOperation.left()), scope, ctes));
            scope.addChild(scopeOf(unwrap(setOperation.right()), scope, ctes));
            return scope;
        }
        if (query instanceof Subquery subquery) {
            scope.addChild(scopeOf(unwrap(subquery), scope, ctes));
            return scope;
        }
        if (query instanceof Values) {
            // VALUES 는 행을 직접 적은 질의라 읽을 소스가 없다 — 보이는 CTE 만 실은 scope 로 끝난다.
            // 여기서 갈라 주지 않으면 아래 캐스트가 터진다: 재귀 CTE 의 시드가 바로 이 자리다
            // (`WITH RECURSIVE t(n) AS (VALUES (1) UNION ALL SELECT …)`).
            return scope;
        }
        Select select = (Select) query;
        registerFromAndJoins(select, scope, ctes);
        collectColumnsAndNestedScopes(select, scope, ctes);
        return scope;
    }

    /** CTE 는 <b>선언 순서대로</b> 등록한다 — 뒤 CTE 가 앞 CTE 를 참조할 수 있다. */
    private Map<String, VisibleCte> registerCtes(Expression query, Scope scope, Map<String, VisibleCte> inherited) {
        With with = (With) query.node("with");
        if (with == null) {
            return inherited;
        }
        Map<String, VisibleCte> visible = new LinkedHashMap<>(inherited);
        for (Expression node : with.list("expressions")) {
            CTE cte = (CTE) node;
            Expression body = unwrap(cte.node("this"));
            Identifier name = aliasIdentifier(cte.node("alias"));
            Scope inner = new Scope(body, scope);
            Map<String, VisibleCte> forBody = visible;
            if (with.flag("recursive") && name != null) {
                // 재귀 CTE 는 자기 몸통 안에서 자기 이름이 보인다. 안 심으면 그 자기 참조가
                // 실테이블로 읽힌다 — 이 클래스가 막으려는 바로 그 오인이다.
                forBody = new LinkedHashMap<>(visible);
                forBody.put(ComparisonKey.fold(name, dialect), new VisibleCte(name.name(), inner));
            }
            fill(inner, body, forBody);
            scope.addChild(inner);
            if (name != null) {
                scope.addSource(name.name(), inner);
                visible.put(ComparisonKey.fold(name, dialect), new VisibleCte(name.name(), inner));
            }
        }
        return visible;
    }

    private void registerFromAndJoins(Select select, Scope scope, Map<String, VisibleCte> ctes) {
        From from = select.from();
        if (from != null) {
            registerSource(from.node("this"), scope, ctes);
        }
        for (Expression node : select.joins()) {
            registerSource(((Join) node).target(), scope, ctes);
        }
    }

    private void registerSource(Expression source, Scope scope, Map<String, VisibleCte> ctes) {
        registerOwn(source, scope, ctes);
        // 괄호로 묶은 조인 — 안쪽 조인이 첫 소스 자신에 실려 있다. 첫 소스는 테이블이 아니라 파생 테이블이나 또 다른 묶음일 수 있다.
        if (source != null) {
            for (Expression join : source.list("joins")) {
                registerSource(((Join) join).target(), scope, ctes);
            }
        }
    }

    private void registerOwn(Expression source, Scope scope, Map<String, VisibleCte> ctes) {
        if (source instanceof Table table) {
            scope.addTable(table);
            // 이름은 테이블 자리에 있지만 가리키는 것은 CTE 일 수 있다. 한정자가 붙어 있으면
            // (`s.revenue`) CTE 가 아니다 — CTE 에는 스키마가 없다.
            // 접은 이름으로 찾는다 — 쓰인 그대로 견주면 postgres 의 `WITH "ORDERS" … FROM ORDERS` 가 실테이블
            // orders 를 읽는데도 CTE 로 풀려 Access Rule 이 빠진다.
            VisibleCte cte = table.node("db") == null && table.identifier() != null
                    ? ctes.get(ComparisonKey.fold(table.identifier(), dialect)) : null;
            String name = table.aliasOrName();
            if (cte == null && isVisibleCte(scope.sources().get(name), ctes)) {
                // FROM 이 세운 이름이 같은 글자의 CTE 를 가린다 — 접미를 붙여 비켜 두면 그 이름을 되짚는
                // 쪽(`ORDERS.branch`)이 실테이블 대신 CTE 를 받는다.
                scope.addSource(name, table);
            } else {
                scope.addDistinctSource(name, cte != null ? cte.scope() : table);
            }
            return;
        }
        if (source instanceof Lateral lateral) {
            // LATERAL (…)·CROSS/OUTER APPLY (…) 의 우변도 이 블록의 소스다 — 빠뜨리면 그 안에서
            // 읽는 테이블이 어느 scope 에도 실리지 않아, 그 자리로 읽은 semantic table 은 행·열 권한 없이 나간다.
            // LATERAL VIEW 의 우변은 배열을 펴는 식이라 읽는 테이블이 없다.
            if (!lateral.flag("view")) {
                registerSource(lateral.node("this"), scope, ctes);
            }
            return;
        }
        if (source instanceof Subquery subquery) {
            if (AstNodes.groupsSources(subquery)) {
                // (a JOIN b) — 질의가 아니라 소스 묶음이다.
                registerSource(subquery.node("this"), scope, ctes);
                return;
            }
            // VALUES 도 파생 테이블이 된다 — `FROM (VALUES (1, 2)) AS t(a, b)`. 실테이블이 아니라
            // addTable 은 하지 않는다: 이름은 해소되어야 하지만 읽는 테이블 목록에 새면 안 된다.
            Scope derived = scopeOf(unwrap(subquery), scope, ctes);
            scope.addChild(derived);
            // 별칭 없는 파생 테이블도 소스다. 이름 없이 등록한다 — 빼면 "소스가 없는
            // SELECT" 가 되어 무수식 컬럼 판정이 통째로 어긋난다.
            String name = aliasName(subquery.node("alias"));
            String key = name != null ? name : "";
            if (isVisibleCte(scope.sources().get(key), ctes)) {
                scope.addSource(key, derived);
            } else {
                // 같은 별칭의 실테이블을 덮으면 그 참조가 소스에서 사라져 CTE 참조로 읽히고, Access Rule 이 빠진다.
                scope.addDistinctSource(key, derived);
            }
        }
    }

    private static boolean isVisibleCte(Object source, Map<String, VisibleCte> ctes) {
        return source != null && ctes.values().stream().anyMatch(cte -> cte.scope() == source);
    }

    /**
     * 이 블록의 컬럼을 모으고, 중첩 질의는 자식 scope 로 내린다.
     *
     * <p>둘을 한 번에 도는 이유는 <b>같은 가지치기</b>를 쓰기 때문이다 — 중첩 질의를 만나면
     * 컬럼 수집은 멈추고 scope 생성이 이어받는다. 따로 돌면 두 규칙이 갈라진다.
     */
    private void collectColumnsAndNestedScopes(Select select, Scope scope, Map<String, VisibleCte> ctes) {
        for (Expression child : select.children()) {
            // with 는 이미 CTE scope 로 처리했다. from/joins 의 소스도 마찬가지다.
            if (child instanceof With) {
                continue;
            }
            descend(child, scope, child instanceof From || isJoinList(select, child), ctes);
        }
    }

    private static boolean isJoinList(Select select, Expression child) {
        return select.joins().contains(child);
    }

    private void descend(Expression node, Scope scope, boolean sourcePosition, Map<String, VisibleCte> ctes) {
        if (node instanceof Column column) {
            scope.addColumn(column);
            return;
        }
        Expression query = node instanceof Subquery ? unwrap(node) : node;
        if (query instanceof Select || query instanceof SetOperation) {
            if (!sourcePosition) {
                // WHERE·SELECT·HAVING 안의 서브쿼리 — 상관 참조가 있을 수 있어 부모를 물린다.
                scope.addChild(scopeOf(query, scope, ctes));
            }
            return;
        }
        if (sourcePosition) {
            // 소스 자체는 registerFromAndJoins 가 이미 등록했다. 여기서 줍는 것은 ON 절뿐이다 —
            // ON 의 컬럼은 소스가 아니라 이 블록의 컬럼이다.
            if (node instanceof Join join) {
                if (join.on() != null) {
                    descend(join.on(), scope, false, ctes);
                }
                nestedScopesOfSource(join.target(), scope, ctes);
                nestedScopesOfExploded(join, scope, ctes);
            } else if (node instanceof From from) {
                nestedScopesOfSource(from.node("this"), scope, ctes);
            }
            return;
        }
        for (Expression child : node.children()) {
            descend(child, scope, sourcePosition, ctes);
        }
    }

    /**
     * 소스 자리에서 식이 놓이는 곳 — 괄호로 묶은 조인의 ON, 테이블 함수의 인자, LATERAL VIEW·ARRAY JOIN 이 펴는 식 — 에 든
     * 중첩 질의를 자식 scope 로 내린다. registerSource 와 같은 길을 걷는다. 빠뜨리면 그 질의가 읽는 테이블과 컬럼이 어느
     * scope 에도 실리지 않는다. 그 식 자체의 컬럼은 싣지 않는다: 블록 전체가 아니라 그보다 앞선 소스에 비춰 판정할 이름이다.
     */
    private void nestedScopesOfSource(Expression source, Scope scope, Map<String, VisibleCte> ctes) {
        if (source == null) {
            return;
        }
        if (source instanceof Table table && table.identifier() == null) {
            nestedScopes(table.node("this"), scope, ctes);
        } else if (source instanceof Lateral lateral) {
            if (lateral.flag("view")) {
                nestedScopes(lateral.node("this"), scope, ctes);
            } else {
                nestedScopesOfSource(lateral.node("this"), scope, ctes);
            }
        } else if (source instanceof Subquery subquery && AstNodes.groupsSources(subquery)) {
            nestedScopesOfSource(subquery.node("this"), scope, ctes);
        }
        for (Expression node : source.list("joins")) {
            Join join = (Join) node;
            nestedScopesOfSource(join.target(), scope, ctes);
            nestedScopesOfExploded(join, scope, ctes);
            if (join.on() != null) {
                nestedScopes(join.on(), scope, ctes);
            }
        }
    }

    /** ARRAY JOIN 이 펴는 식 — 대상 소스가 없고 식만 있다. */
    private void nestedScopesOfExploded(Join join, Scope scope, Map<String, VisibleCte> ctes) {
        for (Expression exploded : join.list("expressions")) {
            nestedScopes(exploded, scope, ctes);
        }
    }

    private void nestedScopes(Expression node, Scope scope, Map<String, VisibleCte> ctes) {
        if (node == null) {
            return;
        }
        Expression query = node instanceof Subquery ? unwrap(node) : node;
        if (query instanceof Select || query instanceof SetOperation) {
            scope.addChild(scopeOf(query, scope, ctes));
            return;
        }
        for (Expression child : node.children()) {
            nestedScopes(child, scope, ctes);
        }
    }

    private static String aliasName(Expression alias) {
        Identifier identifier = aliasIdentifier(alias);
        return identifier == null ? null : identifier.name();
    }

    private static Identifier aliasIdentifier(Expression alias) {
        return alias instanceof TableAlias tableAlias ? (Identifier) tableAlias.node("this") : null;
    }
}
