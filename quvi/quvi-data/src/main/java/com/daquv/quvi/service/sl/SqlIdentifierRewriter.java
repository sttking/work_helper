package com.daquv.quvi.service.sl;

import com.daquv.quvi.service.sl.expr.JoinExprAnalyzer;
import com.daquv.quvi.service.sl.expr.SlExprWrapper;
import com.daquv.quvi.exception.BusinessException;
import com.daquv.quvi.exception.ExceptionMessage;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Scope;
import com.daquv.quvi.sqlast.ScopeBuilder;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * wrapper rename cascade — 본문 SQL 안의 OLD 식별자를 NEW 로 바꾼다.
 *
 * <p><b>문자열 리터럴 안의 같은 텍스트는 안전하다</b> — 바꿀 자리를 파싱된 식별자 node 에서만
 * 고르기 때문이다. 정규식 치환은 {@code WHERE memo = '부서코드'} 의 리터럴까지 건드린다.
 *
 * <p><b>바꾼 자리 밖은 원문 그대로 나간다</b>(텍스트 구간 편집). 트리를 다시 찍으면 주석·함수
 * 철자·서식이 함께 바뀌어, 감사 로그에서 무엇이 이 rename 의 결과인지 가릴 수 없게 된다.
 *
 * <p><b>본문은 조각이다</b> — join 은 {@code INNER JOIN b ON …}, expression 은 {@code SUM(x)} 처럼
 * 온전한 문장이 아닐 수 있다. 분석기와 같은 {@link SlExprWrapper} 로 감싸 읽고, 감싼 부분은
 * 떼어 원문 구간만 돌려준다. 감싸지 않고 읽으면 영향 판정(감싸서 읽는다)은 통과한 rename 이
 * 저장 단계에서 "읽지 못해" 로 막힌다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SqlIdentifierRewriter {

    public enum Kind { COLUMN, TABLE }

    private final SlAnalyzerContext slAnalyzerContext;

    /**
     * @param scopeTables ⚠️ <b>COLUMN 에서만</b> 쓰인다 — 그 semantic table 을 가리키는 이름 전부(논리 이름, 그 semantic table
     *                    로만 풀리는 물리 테이블 이름). qualifier 가 이 이름이거나 본문에서 이 이름의 테이블에
     *                    붙은 별칭인 column 토큰, 그리고 unqualified 토큰만 바꾼다. 비면 다른 semantic table 의 동명
     *                    컬럼을 지키려고 한정된 토큰은 하나도 건드리지 않는다.
     * @param otherOwners COLUMN 에서만 쓰인다 — {@code oldName} 을 가진 다른 semantic table 들을 가리키는 이름. 그것만 읽는
     *                    SELECT 의 unqualified 토큰은 그 semantic table 의 컬럼이라 바꾸지 않는다.
     */
    public String renameInExpression(Long versionId, String expr, Kind kind, String oldName,
                                     String newName, Collection<String> scopeTables,
                                     Collection<String> otherOwners) {
        return renameInExpression(versionDialect(versionId), expr, kind, oldName, newName, scopeTables, otherOwners);
    }

    /** @param dialect 그 본문이 읽히는 방언 — 소스가 여럿인 Universe 에서는 그 본문이 짚은 소스의 것이다 */
    public String renameInExpression(Dialect dialect, String expr, Kind kind, String oldName,
                                     String newName, Collection<String> scopeTables,
                                     Collection<String> otherOwners) {
        return rename(dialect, expr, SlExprWrapper::wrapExpressionWithSpan,
                kind, oldName, newName, scopeTables, otherOwners);
    }

    /** {@link #renameInExpression} 의 join 본문판 — 관형을 못 알아본 조각을 join 술어로 읽는다. */
    public String renameInJoin(Long versionId, String expr, Kind kind, String oldName,
                               String newName, Collection<String> scopeTables,
                               Collection<String> otherOwners) {
        return renameInJoin(versionDialect(versionId), expr, kind, oldName, newName, scopeTables, otherOwners);
    }

    public String renameInJoin(Dialect dialect, String expr, Kind kind, String oldName,
                               String newName, Collection<String> scopeTables,
                               Collection<String> otherOwners) {
        return rename(dialect, expr, SlExprWrapper::wrapJoinWithSpan,
                kind, oldName, newName, scopeTables, otherOwners);
    }

    // 방언은 고치는 문장이 사는 version 에서 푼다 — 부르는 사람의 커넥션에서 뽑으면 같은 rename
    // 이 누가 눌렀느냐에 따라 읽히거나 안 읽힌다(그 실패는 "이름을 바꾸지 않았습니다" 로 끝난다).
    private Dialect versionDialect(Long versionId) {
        return Dialect.of(slAnalyzerContext.resolveDialectForVersion(versionId));
    }

    private String rename(Dialect dialect, String sql, Function<String, SlExprWrapper.Wrapped> wrapper,
                          Kind kind, String oldName, String newName, Collection<String> scopeTables,
                          Collection<String> otherOwners) {
        if (sql == null || sql.isBlank()) {
            return sql;
        }
        if (oldName == null || oldName.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "oldName is blank");
        }
        if (newName == null || newName.isBlank()) {
            throw new BusinessException(ExceptionMessage.INVALID_INPUT, "newName is blank");
        }

        SlExprWrapper.Wrapped wrapped = wrapper.apply(sql);
        Expression tree;
        try {
            tree = SqlAst.parseOne(wrapped.sql(), dialect);
        } catch (RuntimeException e) {
            log.warn("[SqlIdentifierRewriter] 파싱 실패 — kind={}, old={}, new={}, msg={}",
                    kind, oldName, newName, e.getMessage());
            throw new BusinessException(ExceptionMessage.INVALID_INPUT,
                    "SQL 을 읽지 못해 이름을 바꾸지 않았습니다: " + e.getMessage());
        }

        Target target = new Target(new ArrayList<>(), wrapped.bodyStart(), wrapped.bodyEnd());
        collect(tree, dialect, target, kind, oldName.toLowerCase(Locale.ROOT), lower(scopeTables), lower(otherOwners));
        if (target.places().isEmpty()) {
            return sql;
        }
        String bare = write(sql, wrapped, target.places(), newName, false, dialect);
        // 점이 든 이름은 맨이름으로 적으면 schema 경로로 읽힌다 — 그 뜻으로 쓴 이름인지 여기서는 알 수 없어 그대로 둔다.
        if (newName.indexOf('.') >= 0 || dialect.tokenizerConfig().identifierQuotes().isEmpty()
                || readsBack(bare, wrapper, dialect, tree, target.places(), newName.strip())) {
            return bare;
        }
        // 맨이름으로 읽히지 않는 이름(공백·기호·예약어)만 감싼다 — 그대로 저장하면 본문이 읽히지 않거나 다른 식으로 읽힌다.
        // 한 본문의 자리는 모두 같게 적는다: 대소문자를 접는 방언에서는 감싼 것과 맨것이 서로 다른 이름이다.
        String quoted = write(sql, wrapped, target.places(), newName, true, dialect);
        return readsBack(quoted, wrapper, dialect, tree, target.places(), newName) ? quoted : bare;
    }

    private static String write(String sql, SlExprWrapper.Wrapped wrapped, List<Place> places,
                                String newName, boolean quote, Dialect dialect) {
        SqlRewrite rewrite = SqlRewrite.of(wrapped.sql());
        for (Place place : places) {
            // 인용된 자리는 언제나 인용한다 — 맨이름으로 바꾸면 대소문자 규칙이 달라진다.
            rewrite.replace(place.identifier(),
                    Identifier.of(place.path() + newName, quote || place.quoted()).sql(dialect));
        }
        // 편집은 본문 구간 안에만 있으므로 앞 감싼 부분은 그대로고, 뒤 감싼 부분은 길이가 그대로다.
        String rewritten = rewrite.apply();
        String body = rewritten.substring(wrapped.bodyStart(),
                rewritten.length() - (wrapped.sql().length() - wrapped.bodyEnd()));
        int leading = sql.indexOf(sql.trim());
        return sql.substring(0, leading) + body + sql.substring(leading + sql.trim().length());
    }

    /**
     * 고쳐 쓴 본문을 다시 읽으면 {@code places} 의 이름만 {@code name} 으로 바뀐 같은 트리인가. 파싱 성공만 보면
     * {@code 주문 금액} 이 별칭 붙은 {@code 주문} 으로 읽히는 것을 놓친다. {@code tree} 를 고친다 — 원문 구간은 그대로다.
     */
    private static boolean readsBack(String body, Function<String, SlExprWrapper.Wrapped> wrapper, Dialect dialect,
                                     Expression tree, List<Place> places, String name) {
        for (Place place : places) {
            place.identifier().set("this", name);
        }
        try {
            return ignoringQuotes(SqlAst.parseOne(wrapper.apply(body).sql(), dialect)).equals(ignoringQuotes(tree));
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static Expression ignoringQuotes(Expression tree) {
        for (Identifier identifier : tree.findAll(Identifier.class)) {
            identifier.set("quoted", false);
        }
        return tree;
    }

    /** 고칠 자리들과, 그중 고쳐도 되는 본문 구간. */
    private record Target(List<Place> places, int bodyStart, int bodyEnd) {
    }

    /** @param path 이름과 한 토큰인 한정자({@link Table#qualifiersInNameToken}) — 토큰을 다시 쓸 때 함께 적는다. 없으면 빈 글 */
    private record Place(Identifier identifier, String path, boolean quoted) {
    }

    private void collect(Expression tree, Dialect dialect, Target target, Kind kind, String oldLower,
                         Set<String> scopeLower, Set<String> otherOwnersLower) {
        switch (kind) {
            case TABLE -> {
                for (Table table : tree.findAll(Table.class)) {
                    addIfMatches(target, table.identifier(), oldLower, table.qualifiersInNameToken());
                }
                // 컬럼의 한정자도 semantic table 이름이다 — 테이블만 바꾸면 `old.col` 이 남는다.
                for (Column column : tree.findAll(Column.class)) {
                    addIfMatches(target, (Identifier) column.node("table"), oldLower, List.of());
                }
            }
            case COLUMN -> {
                Set<String> scopeQualifiers = scopeQualifiers(tree, scopeLower);
                Map<Expression, Scope> blocks = blocks(tree, dialect);
                for (Column column : tree.findAll(Column.class)) {
                    if (!matches(column.identifier(), oldLower)) {
                        continue;
                    }
                    String qualifier = column.qualifier();
                    if (qualifier != null) {
                        // 한정자가 붙은 토큰은 scope 을 알아야만 건드린다. 모르면 다른 semantic table 의
                        // 동명 컬럼을 바꿀 수 있고, 그건 조용히 다른 질의가 된다.
                        if (!scopeQualifiers.contains(qualifier.toLowerCase(Locale.ROOT))) {
                            continue;
                        }
                    } else if (readsOtherOwner(column, blocks, scopeLower, otherOwnersLower)) {
                        continue;
                    }
                    addIfMatches(target, column.identifier(), oldLower, List.of());
                }
            }
        }
    }

    // 영향 판정은 별칭을 그 테이블로 풀어 이 본문을 dependent 로 세었다 — 여기서 별칭을 못 알아보면
    // 미리보기가 고친다고 한 `o.old` 가 옛 이름으로 남는다.
    private static Set<String> scopeQualifiers(Expression tree, Set<String> scopeLower) {
        Set<String> qualifiers = new HashSet<>(scopeLower);
        for (Table table : tree.findAll(Table.class)) {
            String alias = table.aliasName();
            if (alias != null && table.name() != null
                    && scopeLower.contains(table.name().toLowerCase(Locale.ROOT))) {
                qualifiers.add(alias.toLowerCase(Locale.ROOT));
            }
        }
        return qualifiers;
    }

    private static Map<Expression, Scope> blocks(Expression tree, Dialect dialect) {
        Map<Expression, Scope> blocks = new IdentityHashMap<>();
        ScopeBuilder.build(tree, dialect).ifPresent(root ->
                root.traverse().forEach(scope -> blocks.put(scope.expression(), scope)));
        return blocks;
    }

    // SQL 은 한정자 없는 이름을 안쪽 SELECT 부터 찾는다 — 그 이름을 가진 테이블을 읽는 가장 가까운 SELECT 가 소속을 정한다.
    // 어디에도 없으면 조각 바깥의 테이블을 가리키는 토큰이라 바꾼다.
    private static boolean readsOtherOwner(Column column, Map<Expression, Scope> blocks, Set<String> scopeLower,
                                           Set<String> otherOwnersLower) {
        for (Expression at = column.parent(); at != null; at = at.parent()) {
            Scope block = blocks.get(at);
            Owner owner = block == null ? Owner.UNKNOWN : ownerIn(block, scopeLower, otherOwnersLower,
                    Collections.newSetFromMap(new IdentityHashMap<>()));
            if (owner != Owner.UNKNOWN) {
                return owner == Owner.OTHER;
            }
        }
        return false;
    }

    private enum Owner { SCOPE, OTHER, UNKNOWN }

    /** @param visited 재귀 CTE 는 자기를 읽는다 — 이미 본 블록은 다시 내려가지 않는다 */
    private static Owner ownerIn(Scope block, Set<String> scopeLower, Set<String> otherOwnersLower,
                                 Set<Scope> visited) {
        if (!visited.add(block)) {
            return Owner.UNKNOWN;
        }
        Owner owner = Owner.UNKNOWN;
        List<Scope> derived = new ArrayList<>();
        for (Table table : block.tables()) {
            if (block.sources().get(table.aliasOrName()) instanceof Scope cte) {
                derived.add(cte);
                continue;
            }
            String name = table.name() == null ? "" : table.name().toLowerCase(Locale.ROOT);
            // 감싸며 채운 자리표시자는 조각 바깥의 테이블을 대신한다.
            if (scopeLower.contains(name) || JoinExprAnalyzer.WRAPPER_DUMMY_TABLE.equalsIgnoreCase(name)) {
                return Owner.SCOPE;
            }
            if (otherOwnersLower.contains(name)) {
                owner = Owner.OTHER;
            }
        }
        if (owner != Owner.UNKNOWN) {
            return owner;
        }
        // sources 에는 FROM 에 쓰지 않은 CTE 도 들어 있다 — CTE 는 위에서 FROM 에 쓴 것만 담았다.
        block.sources().values().stream()
                .filter(source -> source instanceof Scope scope && !isCteBody(scope))
                .forEach(source -> derived.add((Scope) source));
        if (!(block.expression() instanceof Select)) {
            // 집합 연산과 괄호 질의는 소스가 없고 가지가 읽는다.
            block.children().stream().filter(child -> !isCteBody(child)).forEach(derived::add);
        }
        for (Scope inner : derived) {
            Owner of = ownerIn(inner, scopeLower, otherOwnersLower, visited);
            if (of == Owner.SCOPE) {
                return of;
            }
            if (of == Owner.OTHER) {
                owner = of;
            }
        }
        return owner;
    }

    private static boolean isCteBody(Scope scope) {
        Expression at = scope.expression().parent();
        while (at instanceof Subquery) {
            at = at.parent();
        }
        return at instanceof CTE;
    }

    private static Set<String> lower(Collection<String> names) {
        Set<String> out = new HashSet<>();
        if (names == null) return out;
        for (String name : names) {
            if (name != null && !name.isBlank()) out.add(name.toLowerCase(Locale.ROOT));
        }
        return out;
    }

    private static void addIfMatches(Target target, Identifier identifier, String oldLower, List<Identifier> shared) {
        if (!matches(identifier, oldLower)) {
            return;
        }
        // 감싼 부분(자리표시자 테이블 등)은 원문이 아니다 — 그 이름을 바꾸는 rename 이 와도 건드리지 않는다.
        if (identifier.start() < target.bodyStart() || identifier.end() > target.bodyEnd()) {
            return;
        }
        StringBuilder path = new StringBuilder();
        for (Identifier part : shared) {
            path.append(part.name()).append('.');
        }
        target.places().add(new Place(identifier, path.toString(), identifier.quoted()));
    }

    private static boolean matches(Identifier identifier, String oldLower) {
        return identifier != null && identifier.name() != null
                && identifier.name().toLowerCase(Locale.ROOT).equals(oldLower);
    }
}
