package com.daquv.quvi.service.sql.access;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.UnaryOperator;

import com.daquv.quvi.service.sql.analyze.SemanticRewrite;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Exists;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.Not;
import com.daquv.quvi.sqlast.exp.Or;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Where;

import lombok.extern.slf4j.Slf4j;

/**
 * Access Rule {@code where} 조각을 꽂기 전에 거는 후처리 — 다른 DB Source 를 짚은 subquery 를 값으로 바꾸고,
 * 남은 조각의 이름을 푼다. 꽂기는 여전히 셰이퍼의 마지막 일이고, 여기는 조각 하나를 실행 대상에서 돌 수 있는
 * 모양으로 만드는 자리다.
 *
 * <p><b>값으로 바꾼 술어는 원래 술어와 같은 행을 남긴다 — NULL 까지.</b> 판정은 여전히 권한 table 을 가진 DB 가
 * 운영자의 조건으로 하고, quvi-data 는 그 답을 리터럴로 옮겨 적는다. 그래서 대응이 정확히 서는 모양만 받는다 —
 * {@code EXISTS}·{@code NOT EXISTS} 의 상관 참조는 {@code 안쪽 식 = 바깥 컬럼} 등식뿐이고, {@code IN}·{@code NOT IN}
 * 의 subquery 는 상관 참조가 없어야 한다. 그 밖의 모양은 거부한다.
 *
 * <p><b>함정</b>: 무수식 컬럼의 소속은 셰이퍼의 상관 참조 판정과 같아야 한다 — 바깥 semantic table 의 컬럼 이름이면
 * subquery 안에 있어도 바깥 것으로 본다. 둘이 갈리면 값으로 바꾼 술어와 꽂힌 술어가 다른 컬럼을 본다.
 */
@Slf4j
final class AccessRuleFragments {

    /**
     * 옮겨 적을 수 있는 값(행 × 상관 컬럼)의 상한 — 값이 문장에 리터럴로 들어가므로 끝이 있어야 한다. 넘으면 거부한다.
     * 행이 아니라 값을 세는 것은 어느 DBMS 가 받을지 모르는 문장을 작게 두려는 것이다 — 한 컬럼이면 이만큼이 IN 목록으로
     * 나가고, 컬럼이 늘어도 문장에 싣는 리터럴은 늘리지 않는다.
     */
    static final int MAX_FETCHED_VALUES = 10_000;

    // OR 를 한 줄로 이으면 트리가 항 수만큼 깊어져 다시 읽을 때 파서의 깊이 한도에 걸린다. 이만큼씩 끊고
    // 그 묶음을 반씩 괄호로 감싸 깊이가 항 수의 log 로만 늘게 한다.
    private static final int OR_RUN = 16;

    /** Oracle 은 IN 목록이 1000 개를 넘으면 문장째 거부한다(ORA-01795) — 그 안에서 끊어 OR 로 잇는다. */
    static final int IN_LIST_CHUNK = 1000;

    private static final String HOLDER = "SELECT 1 WHERE ";

    private AccessRuleFragments() {}

    /** @param rejection {@code null} 이 아니면 이 조각은 못 건다 — 사유는 값·소스의 정체를 담지 않는다 */
    record Compiled(String sql, String rejection) {

        boolean rejected() {
            return rejection != null;
        }
    }

    /** 모양이 대응을 세울 수 없다 — 사유가 곧 거부 문장이다. */
    private static final class Unsupported extends RuntimeException {

        Unsupported(String message) {
            super(message);
        }
    }

    /**
     * @param sentinelized  {@code {{변수}}} 가 sentinel 리터럴로 바뀐 조각
     * @param selfNames     규칙 semantic table 의 이름·물리 테이블 이름(소문자) — 이것으로 수식된 컬럼은 바깥 것이다
     * @param outerColumns  규칙 semantic table 의 컬럼 이름(소문자) — subquery 안의 이 무수식 이름은 바깥 것이다
     * @param restoreTokens sentinel 을 {@code {{변수}}} 로 되돌린다 — 다른 소스로 보내는 문장에 쓴다
     * @param targetSourceId 조각이 꽂힐 문장의 소스(binding) — 남은 이름은 이 소스의 semantic table 로만 푼다
     * @return 파싱조차 못 하면 입력 그대로(사유는 셰이퍼가 원래 자리에서 낸다)
     */
    static Compiled compile(String sentinelized, Dialect dialect, Map<String, Object> manifest,
                            Set<String> selfNames, Set<String> outerColumns, AccessRuleSources sources,
                            UnaryOperator<String> restoreTokens, RequestAttributes attributes,
                            Object targetSourceId) {
        String holder = HOLDER + sentinelized;
        Expression parsed;
        try {
            parsed = SqlAst.parseOne(holder, dialect);
        } catch (RuntimeException e) {
            return new Compiled(sentinelized, null);
        }
        if (!(parsed instanceof Select root)) {
            return new Compiled(sentinelized, null);
        }

        SqlRewrite foreignEdits = SqlRewrite.of(holder);
        boolean replaced = false;
        for (Select sub : outermostSubqueries(root)) {
            Set<String> tables = tableNames(sub);
            if (tables.isEmpty()) {
                continue;
            }
            AccessRuleSources.Foreign foreign;
            try {
                foreign = sources.locate(tables);
            } catch (AccessRuleSources.Refused e) {
                return new Compiled(null, e.getMessage());
            } catch (RuntimeException e) {
                log.warn("Access Rule 조각의 DB Source 판정 실패", e);
                return new Compiled(null, "Access Rule 이 짚은 테이블의 DB Source 를 판정하지 못했습니다.");
            }
            if (foreign == null) {
                continue;
            }
            try {
                Site site = siteOf(sub);
                Lookup lookup = new Lookup(foreign, manifest, restoreTokens, attributes, dialect);
                String replacement = site.exists()
                        ? existsReplacement(holder, site, selfNames, outerColumns, lookup)
                        : inReplacement(holder, site, selfNames, outerColumns, lookup);
                foreignEdits.replace(site.top(), "(" + replacement + ")");
                replaced = true;
            } catch (Unsupported | AccessRuleSources.Refused e) {
                return new Compiled(null, e.getMessage());
            } catch (RuntimeException e) {
                // 사유에 예외 문구를 싣지 않는다 — 다른 소스의 정체와 값이 거부 문장으로 새지 않게.
                log.warn("Access Rule 의 다른 DB Source 조회 실패", e);
                return new Compiled(null, "다른 DB Source 의 권한 조건을 조회하지 못했습니다.");
            }
        }

        String text = holder;
        Expression local = parsed;
        if (replaced) {
            text = foreignEdits.apply();
            try {
                local = SqlAst.parseOne(text, dialect);
            } catch (RuntimeException e) {
                log.warn("값으로 옮긴 Access Rule 조각을 다시 읽지 못했다: {}", e.getMessage());
                return new Compiled(null, "다른 DB Source 의 권한 조건을 옮겨 적지 못했습니다.");
            }
        }
        String resolved = SemanticRewrite.applyToRuleFragment(text, local, dialect, manifest, outerColumns,
                targetSourceId).sql();
        return new Compiled(resolved.substring(HOLDER.length()), null);
    }

    // -- 자리 ----------------------------------------------------------

    /**
     * 값으로 바꿀 자리 — {@code EXISTS} 나 subquery 를 받은 {@code IN}. {@code top} 은 그 자리를 감싼 NOT·괄호까지 포함한
     * 바깥 끝이고, 거기를 통째로 갈아 끼운다.
     */
    private record Site(Select subquery, Expression node, Expression top, boolean negated) {

        boolean exists() {
            return node instanceof Exists;
        }
    }

    private static Site siteOf(Select sub) {
        Expression up = sub.parent();
        if (up instanceof Subquery) {
            up = up.parent();
        }
        if (!(up instanceof Exists) && !(up instanceof In in && in.node("query") != null)) {
            throw new Unsupported("다른 DB Source 의 테이블은 규칙에서 EXISTS 나 IN (subquery) 로만 짚을 수 있습니다.");
        }
        Expression top = up;
        boolean negated = false;
        for (Expression at = up.parent(); at instanceof Not || at instanceof Paren; at = at.parent()) {
            if (at instanceof Not) {
                negated = !negated;
            }
            top = at;
        }
        // 값 목록은 UNKNOWN 을 거짓으로 적는다. AND·OR 만 거쳐 WHERE 에 닿으면 둘이 같은 행을 남기지만, 그 위에
        // NOT·비교·함수가 있으면 갈린다 — NOT (x IN (…) OR y) 에서 UNKNOWN 이던 행이 참이 된다.
        for (Expression at = top.parent(); !(at instanceof Where); at = at.parent()) {
            if (!(at instanceof And || at instanceof Or || at instanceof Paren)) {
                throw new Unsupported("다른 DB Source 의 테이블을 짚는 EXISTS·IN 은 바로 앞의 NOT 말고는 AND·OR 로만"
                        + " 다른 조건과 이을 수 있습니다 - 그 위에 NOT 이나 식이 있으면 옮겨 적은 조건이 NULL 행을 다르게"
                        + " 남깁니다.");
            }
        }
        return new Site(sub, up, top, negated);
    }

    /** 조각 맨 바깥에서 바로 열린 subquery 들 — 그 안의 중첩은 바깥 subquery 와 한 소스여야 한다. */
    private static List<Select> outermostSubqueries(Select root) {
        List<Select> out = new ArrayList<>();
        for (Select select : root.findAll(Select.class)) {
            if (select != root && select.findAncestor(Select.class).orElse(null) == root) {
                out.add(select);
            }
        }
        return out;
    }

    /** subquery(와 그 안의 중첩)가 짚은 테이블 — 스키마 접두가 있으면 붙인 채로. */
    private static Set<String> tableNames(Select sub) {
        Set<String> names = new LinkedHashSet<>();
        for (Table table : sub.findAll(Table.class)) {
            if (table.name() == null || table.identifier() == null) {
                continue;
            }
            List<String> parts = new ArrayList<>(3);
            for (String key : List.of("catalog", "db")) {
                if (table.node(key) instanceof Identifier part && part.name() != null) {
                    parts.add(part.name());
                }
            }
            parts.add(table.name());
            names.add(String.join(".", parts));
        }
        return names;
    }

    // -- EXISTS --------------------------------------------------------

    private static String existsReplacement(String holder, Site site, Set<String> selfNames,
                                            Set<String> outerColumns, Lookup lookup) {
        Select sub = site.subquery();
        requirePlainSelect(sub);
        Correlation correlation = correlate(holder, sub, selfNames, outerColumns);
        List<String> outerSides = correlation.outerSides();

        String from = fromClause(holder, sub);
        String filter = correlation.locals().isEmpty() ? "" : " WHERE " + String.join(" AND ", correlation.locals());
        if (outerSides.isEmpty()) {
            boolean found = !lookup.fetch("SELECT 1 " + from + filter, 1).isEmpty();
            return found != site.negated() ? "1 = 1" : "1 = 0";
        }

        int maxRows = MAX_FETCHED_VALUES / outerSides.size();
        List<Object[]> rows = lookup.fetch("SELECT DISTINCT " + String.join(", ", correlation.innerSides()) + " "
                + from + filter, maxRows + 1);
        tooMany(rows, maxRows);
        Set<List<String>> tuples = tuples(rows, outerSides.size(), lookup);
        if (tuples.isEmpty()) {
            return site.negated() ? "1 = 1" : "1 = 0";
        }
        String matches = matching(outerSides, tuples);
        if (!site.negated()) {
            return matches;
        }
        // 바깥 값이 NULL 이면 맞는 행이 없으므로 NOT EXISTS 는 참이다 — NOT (… IN …) 만 쓰면 그 행이 빠진다.
        List<String> nulls = new ArrayList<>();
        for (String outer : outerSides) {
            nulls.add(outer + " IS NULL");
        }
        return String.join(" OR ", nulls) + " OR NOT (" + matches + ")";
    }

    /**
     * EXISTS 의 WHERE 를 가른 것 — {@code outerSides[i] = innerSides[i]} 가 상관 등식 하나씩이고, {@code locals} 는
     * 바깥을 보지 않는 조건이라 그대로 다른 소스로 간다.
     */
    private record Correlation(List<String> outerSides, List<String> innerSides, List<String> locals) {}

    private static Correlation correlate(String holder, Select sub, Set<String> selfNames, Set<String> outerColumns) {
        Set<String> innerNames = innerSourceNames(sub);
        List<String> outerSides = new ArrayList<>();
        List<String> innerSides = new ArrayList<>();
        List<String> locals = new ArrayList<>();
        Set<Column> correlated = Collections.newSetFromMap(new IdentityHashMap<>());
        Expression where = sub.where() == null ? null : sub.where().node("this");
        for (Expression conjunct : conjuncts(where)) {
            List<Column> outer = outerColumnsIn(conjunct, innerNames, selfNames, outerColumns);
            if (outer.isEmpty()) {
                locals.add("(" + text(holder, conjunct) + ")");
                continue;
            }
            Expression bare = unwrap(conjunct);
            if (!(bare instanceof EQ eq) || outer.size() != 1) {
                throw new Unsupported(correlationShape());
            }
            Column outerColumn = outer.get(0);
            Expression inner;
            if (eq.left() == outerColumn) {
                inner = eq.right();
            } else if (eq.right() == outerColumn) {
                inner = eq.left();
            } else {
                throw new Unsupported(correlationShape());
            }
            correlated.add(outerColumn);
            outerSides.add(text(holder, outerColumn));
            innerSides.add(text(holder, inner));
        }
        // 상관 참조가 등식 밖(투영·JOIN ON·중첩 subquery)에 있으면 값 목록 하나로 옮길 수 없다.
        for (Column column : sub.findAll(Column.class)) {
            if (!correlated.contains(column) && isOuter(column, innerNames, selfNames, outerColumns)) {
                throw new Unsupported(correlationShape());
            }
        }
        return new Correlation(outerSides, innerSides, locals);
    }

    private static Set<List<String>> tuples(List<Object[]> rows, int width, Lookup lookup) {
        // NULL 은 등식을 참으로 만들지 못한다 — 그 행은 EXISTS 를 세우지 않는다.
        Set<List<String>> tuples = new LinkedHashSet<>();
        for (Object[] row : rows) {
            List<String> tuple = lookup.literals(row, width);
            if (tuple != null) {
                tuples.add(tuple);
            }
        }
        return tuples;
    }

    /** @param tuples 비어 있지 않고 NULL 이 없다 */
    private static String matching(List<String> outerSides, Set<List<String>> tuples) {
        if (outerSides.size() == 1) {
            List<String> values = new ArrayList<>();
            for (List<String> tuple : tuples) {
                values.add(tuple.get(0));
            }
            return inList(outerSides.get(0), values);
        }
        // 앞 컬럼들이 같은 쌍은 마지막 컬럼의 IN 하나로 모은다. IN 은 등식의 OR 이고 AND 는 3값 논리에서도 OR 에
        // 분배되므로 NULL 인 바깥 값까지 같은 행을 남긴다.
        int last = outerSides.size() - 1;
        Map<List<String>, List<String>> byLeading = new LinkedHashMap<>();
        for (List<String> tuple : tuples) {
            byLeading.computeIfAbsent(tuple.subList(0, last), k -> new ArrayList<>()).add(tuple.get(last));
        }
        List<String> each = new ArrayList<>();
        for (Map.Entry<List<String>, List<String>> group : byLeading.entrySet()) {
            List<String> conditions = new ArrayList<>();
            for (int i = 0; i < last; i++) {
                conditions.add(outerSides.get(i) + " = " + group.getKey().get(i));
            }
            List<String> values = group.getValue();
            conditions.add(values.size() == 1
                    ? outerSides.get(last) + " = " + values.get(0)
                    : inList(outerSides.get(last), values));
            each.add("(" + String.join(" AND ", conditions) + ")");
        }
        return anyOf(each);
    }

    private static String correlationShape() {
        return "다른 DB Source 의 테이블을 짚는 EXISTS 는 바깥 컬럼을 '안쪽 식 = 바깥 컬럼' 등식으로만 참조할 수 있습니다.";
    }

    // -- IN ------------------------------------------------------------

    private static String inReplacement(String holder, Site site, Set<String> selfNames,
                                        Set<String> outerColumns, Lookup lookup) {
        Select sub = site.subquery();
        Set<String> innerNames = innerSourceNames(sub);
        for (Column column : sub.findAll(Column.class)) {
            if (isOuter(column, innerNames, selfNames, outerColumns)) {
                throw new Unsupported("다른 DB Source 의 테이블을 짚는 IN (subquery) 는 바깥 컬럼을 참조할 수 없습니다.");
            }
        }
        if (sub.projections().size() != 1) {
            throw new Unsupported("다른 DB Source 의 테이블을 짚는 IN (subquery) 는 컬럼 하나만 고를 수 있습니다.");
        }
        Expression lhs = site.node().node("this");
        if (lhs == null || !lhs.hasSpan()) {
            throw new Unsupported("다른 DB Source 의 테이블을 짚는 IN 의 왼쪽을 읽지 못했습니다.");
        }
        List<Object[]> rows = lookup.fetch(text(holder, sub), MAX_FETCHED_VALUES + 1);
        tooMany(rows, MAX_FETCHED_VALUES);
        boolean hasNull = false;
        Set<String> values = new LinkedHashSet<>();
        for (Object[] row : rows) {
            List<String> value = lookup.literals(row, 1);
            if (value == null) {
                hasNull = true;
            } else {
                values.add(value.get(0));
            }
        }
        String left = text(holder, lhs);
        if (!site.negated()) {
            return values.isEmpty() ? "1 = 0" : inList(left, new ArrayList<>(values));
        }
        // NOT IN 은 목록에 NULL 이 있으면 어떤 행도 참이 아니다 — 빈 목록이면 모든 행이 참이다.
        if (hasNull) {
            return "1 = 0";
        }
        return values.isEmpty() ? "1 = 1" : "NOT (" + inList(left, new ArrayList<>(values)) + ")";
    }

    // -- 다른 소스에서 읽기 ----------------------------------------------

    /**
     * 다른 소스에서 읽어 이 조각의 리터럴로 옮겨 적는 데 드는 것.
     *
     * @param dialect 값을 옮겨 적을 문장(규칙이 걸리는 쪽)의 방언 — 읽는 문장은 {@code foreign} 의 방언으로 푼다
     */
    private record Lookup(AccessRuleSources.Foreign foreign, Map<String, Object> manifest,
                          UnaryOperator<String> restoreTokens, RequestAttributes attributes, Dialect dialect) {

        /**
         * 그 소스의 방언으로 이름을 풀고, {@code {{변수}}} 를 되돌려 보낸다. 이름 해소가 sentinel 상태에서 도는
         * 이유는 토큰이 그 자체로 SQL 이 아니라서다.
         */
        List<Object[]> fetch(String sentinelized, int maxRows) {
            Dialect foreignDialect;
            try {
                foreignDialect = Dialect.of(foreign.dialect());
            } catch (IllegalArgumentException e) {
                throw new Unsupported("다른 DB Source 의 문법을 알 수 없어 권한 조건을 조회하지 못했습니다.");
            }
            Expression parsed;
            try {
                parsed = SqlAst.parseOne(sentinelized, foreignDialect);
            } catch (RuntimeException e) {
                throw new Unsupported("다른 DB Source 에 보낼 권한 조건을 읽지 못했습니다.");
            }
            String resolved = SemanticRewrite.applyToRuleFragment(sentinelized, parsed, foreignDialect, manifest,
                    Set.of(), foreign.sourceId()).sql();
            List<Object[]> rows = foreign.fetch(restoreTokens.apply(resolved), attributes, maxRows);
            log.info("[access-rule] 다른 DB Source 의 subquery 를 값으로 옮김 - rows={}", rows.size());
            return rows;
        }

        /** @return 행의 앞 {@code width} 값의 리터럴 — 그중 하나라도 NULL(또는 없는 칸)이면 {@code null} */
        List<String> literals(Object[] row, int width) {
            List<String> out = new ArrayList<>(width);
            for (int i = 0; i < width; i++) {
                Object value = i < row.length ? row[i] : null;
                if (value == null) {
                    return null;
                }
                out.add(literal(value, dialect));
            }
            return out;
        }
    }

    private static void tooMany(List<Object[]> rows, int maxRows) {
        if (rows.size() > maxRows) {
            throw new Unsupported("다른 DB Source 의 권한 조건 결과가 " + maxRows
                    + "행을 넘어 옮겨 적지 않습니다.");
        }
    }

    // -- 모양 ----------------------------------------------------------

    // EXISTS 를 다른 소스로 보낼 때는 FROM·JOIN·WHERE 만으로 읽기를 다시 지어 그 밖의 절은 버려진다. 계층 절
    // (START WITH·CONNECT BY)·PREWHERE·집계·정렬·상한·CTE 는 버리면 남는 행이 달라지므로 거부한다. 허용 목록이어야
    // 한다 — 막을 절을 적는 목록이면 파서가 새 절을 읽게 될 때마다 그 절이 조용히 빠진다.
    private static final Set<String> REBUILT_CLAUSES = Set.of("expressions", "from", "joins", "where", "distinct",
            "hint");

    private static void requirePlainSelect(Select sub) {
        for (String key : sub.args().keySet()) {
            if (!REBUILT_CLAUSES.contains(key)) {
                throw new Unsupported("다른 DB Source 의 테이블을 짚는 EXISTS 에는 FROM·JOIN·WHERE 밖의 절(계층 절·"
                        + "PREWHERE·GROUP BY·HAVING·ORDER BY·행 상한·WITH 등)을 쓸 수 없습니다.");
            }
        }
        if (sub.from() == null) {
            throw new Unsupported("다른 DB Source 의 테이블을 짚는 EXISTS 를 읽지 못했습니다.");
        }
    }

    private static List<Expression> conjuncts(Expression where) {
        List<Expression> out = new ArrayList<>();
        if (where == null) {
            return out;
        }
        Expression bare = unwrap(where);
        if (bare instanceof And and) {
            out.addAll(conjuncts(and.left()));
            out.addAll(conjuncts(and.right()));
        } else {
            out.add(where);
        }
        return out;
    }

    private static Expression unwrap(Expression node) {
        Expression at = node;
        while (at instanceof Paren paren && paren.node("this") != null) {
            at = paren.node("this");
        }
        return at;
    }

    private static List<Column> outerColumnsIn(Expression node, Set<String> innerNames, Set<String> selfNames,
                                               Set<String> outerColumns) {
        List<Column> out = new ArrayList<>();
        for (Column column : node.findAll(Column.class)) {
            if (isOuter(column, innerNames, selfNames, outerColumns)) {
                out.add(column);
            }
        }
        return out;
    }

    /**
     * 바깥(규칙 semantic table) 컬럼인가. 셰이퍼가 subquery 안에서 상관 참조를 고르는 눈과 같다 — 수식이 바깥 이름이고
     * 안쪽이 그 이름을 세우지 않았거나, 무수식인데 바깥 semantic table 의 컬럼 이름이면 바깥 것이다.
     */
    private static boolean isOuter(Column column, Set<String> innerNames, Set<String> selfNames,
                                   Set<String> outerColumns) {
        String name = column.name();
        if (name == null || name.isBlank()) {
            return false;
        }
        String qualifier = column.qualifier();
        if (qualifier != null) {
            String lower = qualifier.toLowerCase(Locale.ROOT);
            return !innerNames.contains(lower) && selfNames.contains(lower);
        }
        return outerColumns.contains(name.toLowerCase(Locale.ROOT));
    }

    /** 규칙 안 서브쿼리가 자기 FROM 에 세운 이름들 — 그 이름으로 수식된 컬럼은 이 semantic table 것이 아니다. */
    static Set<String> innerSourceNames(Expression sub) {
        Set<String> names = new LinkedHashSet<>();
        for (Table table : sub.findAll(Table.class)) {
            addLower(names, table.name());
            addLower(names, table.aliasName());
        }
        return names;
    }

    static void addLower(Set<String> into, String value) {
        if (value != null && !value.isBlank()) {
            into.add(value.toLowerCase(Locale.ROOT));
        }
    }

    private static String fromClause(String holder, Select sub) {
        Expression from = sub.from();
        int end = from.end();
        for (Expression join : sub.joins()) {
            end = Math.max(end, join.end());
        }
        return holder.substring(from.start(), end);
    }

    private static String text(String holder, Expression node) {
        if (!node.hasSpan()) {
            throw new Unsupported("다른 DB Source 의 권한 조건을 읽지 못했습니다.");
        }
        return holder.substring(node.start(), node.end());
    }

    // -- 리터럴 --------------------------------------------------------

    private static String inList(String left, List<String> values) {
        List<String> chunks = new ArrayList<>();
        for (int i = 0; i < values.size(); i += IN_LIST_CHUNK) {
            List<String> chunk = values.subList(i, Math.min(values.size(), i + IN_LIST_CHUNK));
            chunks.add(left + " IN (" + String.join(", ", chunk) + ")");
        }
        return chunks.size() == 1 ? chunks.get(0) : "(" + String.join(" OR ", chunks) + ")";
    }

    private static String anyOf(List<String> terms) {
        if (terms.size() <= OR_RUN) {
            return "(" + String.join(" OR ", terms) + ")";
        }
        int half = terms.size() / 2;
        return "(" + anyOf(terms.subList(0, half)) + " OR " + anyOf(terms.subList(half, terms.size())) + ")";
    }

    /**
     * 문자열과 숫자만 옮겨 적는다. 날짜·시각은 방언마다 리터럴 모양이 달라 한 벌로 적을 수 없고, 참·거짓은
     * 리터럴이 없는 방언이 있다 — 못 적는 값은 거부한다.
     *
     * @param dialect 값을 옮겨 적을 문장(규칙이 걸리는 쪽)의 방언 — 값을 읽어 온 DB Source 의 방언이 아니다
     */
    static String literal(Object value, Dialect dialect) {
        if (value instanceof String || value instanceof Character) {
            String literal = dialect.untrustedStringLiteral(value.toString());
            if (literal == null) {
                throw new Unsupported("다른 DB Source 의 권한 조건 결과에 SQL 로 안전하게 적을 수 없는 글자가 있어 "
                        + "옮겨 적지 않습니다.");
            }
            return literal;
        }
        if (value instanceof BigDecimal decimal) {
            return decimal.toPlainString();
        }
        if (value instanceof Integer || value instanceof Long || value instanceof Short
                || value instanceof Byte || value instanceof BigInteger) {
            return value.toString();
        }
        if ((value instanceof Double || value instanceof Float)
                && Double.isFinite(((Number) value).doubleValue())) {
            return BigDecimal.valueOf(((Number) value).doubleValue()).toPlainString();
        }
        throw new Unsupported("다른 DB Source 의 권한 조건 결과는 문자열·숫자만 옮겨 적습니다 — "
                + value.getClass().getSimpleName() + " 값이 있습니다.");
    }
}
