package com.daquv.quvi.service.queryguard.gate.similarity.wlknn;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.exp.AggFunc;
import com.daquv.quvi.sqlast.exp.Add;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Between;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.DPipe;
import com.daquv.quvi.sqlast.exp.Distinct;
import com.daquv.quvi.sqlast.exp.Div;
import com.daquv.quvi.sqlast.exp.IntDiv;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Fetch;
import com.daquv.quvi.sqlast.exp.Exists;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.GT;
import com.daquv.quvi.sqlast.exp.GTE;
import com.daquv.quvi.sqlast.exp.Group;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.LT;
import com.daquv.quvi.sqlast.exp.LTE;
import com.daquv.quvi.sqlast.exp.Like;
import com.daquv.quvi.sqlast.exp.Limit;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Mul;
import com.daquv.quvi.sqlast.exp.NEQ;
import com.daquv.quvi.sqlast.exp.Not;
import com.daquv.quvi.sqlast.exp.Or;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Order;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Sub;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;
import com.daquv.quvi.sqlast.exp.Union;
import com.daquv.quvi.sqlast.exp.Window;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * 성능에 민감한 SQL 특징 추출 — <b>지문이 못 보는 축</b>을 텍스트만으로 뽑는다.
 *
 * <p>커널은 테이블을 갈아 끼우면 지문이 조금 움직이고 리터럴을 바꾸면 전혀 움직이지 않는다.
 * 여기서 뽑는 것은 그 반대쪽 — 조인·서브질의·집계·LIKE 갈래·상관 참조 같은, 같은 모양인데
 * 소요가 자릿수로 갈리는 자리들이다. 판정은 이것을 <b>점수에 쓰지 않는다</b>. 어느 이력이
 * 그 질의에 대해 증언할 자격이 있는지를 가릴 때만 쓴다.
 *
 * <p><b>카탈로그도 실행 계획도 읽지 않는다.</b> 통계가 있을 때만 계산하던 선택도 버킷과 개략
 * 작업량 추정은 이식하지 않았다 — 호출 경로에서 통계가 언제나 없어 죽어 있던 코드다.
 */
final class SqlFeatures {

    private SqlFeatures() {
    }

    private static final String DERIVED = "<derived>";
    private static final String UNKNOWN_TABLE = "?";
    private static final String UNQUALIFIED = "<u>";
    private static final String ANONYMOUS_RELATION = "<anon>";

    /** 상류가 클래스로 승격한 함수 중 우리 승격표에 없는 것. 이름으로 알아본다 — 아래 {@link #isRegexpLike}. */
    private static final String REGEXP_LIKE = "REGEXP_LIKE";

    // Features#counts 중 Breakers 가 읽는 키. 철자는 바꾸지 않는다 — SqlFeatureConformanceTest 가
    // 키 철자까지 golden 과 대조한다.
    static final String NUM_CORRELATED_SUBQUERIES = "num_correlated_subqueries";
    static final String NUM_CROSS_JOINS = "num_cross_joins";
    static final String NUM_LIKE_JOINS = "num_like_joins";
    static final String LEADING_WILDCARD_LIKE = "leading_wildcard_like";
    static final String REGEX = "regex";
    static final String ARITH_ON_COL = "arith_on_col";
    static final String CONCAT_ON_COL = "concat_on_col";
    static final String GROUPBY = "groupby";
    static final String DISTINCT = "distinct";
    static final String WINDOW = "window";

    @SafeVarargs
    private static Class<? extends Expression>[] types(Class<? extends Expression>... types) {
        return types;
    }

    private static final Class<? extends Expression>[] INEQS = types(GT.class, GTE.class, LT.class, LTE.class);
    private static final Class<? extends Expression>[] CMPS =
            types(EQ.class, NEQ.class, GT.class, GTE.class, LT.class, LTE.class);

    /**
     * 한 질의의 특징.
     *
     * @param counts     질의 수준 개수(조인·서브질의·집계·LIKE·상관 참조 …)
     * @param cat        분류된 술어(COL=CONST 인가 COL=COL 인가, 접두 LIKE 인가 포함 LIKE 인가 …)
     * @param tables     실테이블 이름
     * @param columns    {@code 테이블.컬럼} 토큰
     * @param joinTokens 조인 술어의 컬럼 동일성 토큰
     */
    record Features(Map<String, Integer> counts, Map<String, Integer> cat,
                    Set<String> tables, Set<String> columns, Set<String> joinTokens) {
    }

    static Features extract(Expression root) {
        Map<String, Integer> counts = new HashMap<>();
        Map<String, Integer> cat = new HashMap<>();
        Set<String> tables = new LinkedHashSet<>();
        Set<String> columns = new TreeSet<>();
        Set<String> joinTokens = new TreeSet<>();

        Resolver resolver = resolver(root, tables);
        // 술어 분류가 상관 참조 여부(:CORR)를 이 집합으로 가리므로 상관 참조를 먼저 모은다.
        Set<Expression> outerRefs = collectCorrelation(root, counts, cat);
        collectQueryCounts(root, counts, cat);
        collectPredicates(root, outerRefs, resolver, counts, cat, joinTokens);
        collectColumns(root, resolver, columns);
        collectJoins(root, counts);

        return new Features(counts, cat, tables, columns, joinTokens);
    }

    /** 별칭 → 테이블 이름(문장 전체 기준. 셀프 조인 별칭은 서로 다른 키로 남는다). {@code tables} 도 채운다. */
    private static Resolver resolver(Expression root, Set<String> tables) {
        Map<String, String> aliasToTable = new LinkedHashMap<>();
        for (Expression node : AstWalk.findAll(root, Table.class)) {
            Table table = (Table) node;
            aliasToTable.put(nullToEmpty(table.aliasOrName()), nullToEmpty(table.name()));
            tables.add(nullToEmpty(table.name()));
        }
        for (Expression node : AstWalk.findAll(root, Subquery.class)) {
            String alias = aliasOf(node);
            if (!alias.isEmpty()) {
                aliasToTable.put(alias, DERIVED);
            }
        }
        return new Resolver(aliasToTable, tables);
    }

    // ── 상관 참조 ─────────────────────────────────────────────────────

    /** 상관 서브질의를 세고, 바깥 SELECT 를 짚는 컬럼 node 들(동일성 기준)을 돌려준다. */
    private static Set<Expression> collectCorrelation(Expression root, Map<String, Integer> counts,
                                                      Map<String, Integer> cat) {
        Set<Expression> outerRefs = Collections.newSetFromMap(new IdentityHashMap<>());
        int correlatedSubqueries = 0;
        for (Expression node : AstWalk.findAll(root, Select.class)) {
            if (node == root) {
                continue;
            }
            Select select = (Select) node;
            int depth = addOuterRefs(select, outerRefs);
            if (depth == 0) {
                continue;
            }
            cat.merge(correlationKind(select), 1, Integer::sum);
            counts.merge("correlated_predicate_count", correlatedPredicates(select, outerRefs), Integer::sum);
            counts.merge("correlation_depth", depth, Math::max);
            correlatedSubqueries++;
        }
        counts.put(NUM_CORRELATED_SUBQUERIES, correlatedSubqueries);
        return outerRefs;
    }

    /** 이 SELECT 바로 아래의 바깥 참조 컬럼을 {@code outerRefs} 에 더하고, 가장 먼 거리를 돌려준다(없으면 0). */
    private static int addOuterRefs(Select select, Set<Expression> outerRefs) {
        int maxDepth = 0;
        for (Expression columnNode : AstWalk.findAll(select, Column.class)) {
            Column column = (Column) columnNode;
            if (column.findAncestor(Select.class).orElse(null) != select) {
                continue;
            }
            Defining defining = definingSelect(column);
            if (defining.select() != null && defining.select() != select && defining.depth() > 0) {
                maxDepth = Math.max(maxDepth, defining.depth());
                outerRefs.add(column);
            }
        }
        return maxDepth;
    }

    private static int correlatedPredicates(Select select, Set<Expression> outerRefs) {
        int found = 0;
        for (Expression pred : AstWalk.findAll(select, join(CMPS, Like.class, Between.class))) {
            if (referencesOuter(pred, outerRefs)) {
                found++;
            }
        }
        for (Expression pred : AstWalk.findAll(select, Anonymous.class)) {
            if (isRegexpLike(pred) && referencesOuter(pred, outerRefs)) {
                found++;
            }
        }
        return found;
    }

    // ── 질의 수준 개수 ────────────────────────────────────────────────

    private static void collectQueryCounts(Expression root, Map<String, Integer> counts,
                                           Map<String, Integer> cat) {
        List<Expression> selects = AstWalk.findAll(root, Select.class);
        counts.put("num_tables", AstWalk.findAll(root, Table.class).size());
        counts.put("num_subqueries", Math.max(0, selects.size() - 1));
        int maxDepth = 0;
        for (Expression select : selects) {
            maxDepth = Math.max(maxDepth, selectDepth(select));
        }
        counts.put("max_subquery_depth", maxDepth);
        counts.put(GROUPBY, AstWalk.findAll(root, Group.class).size());
        counts.put(DISTINCT, AstWalk.findAll(root, Distinct.class).size());
        counts.put("orderby", AstWalk.findAll(root, Order.class).size());
        counts.put("union", AstWalk.findAll(root, Union.class).size());
        counts.put("or", AstWalk.findAll(root, Or.class).size());
        counts.put("and", AstWalk.findAll(root, And.class).size());
        counts.put(WINDOW, AstWalk.findAll(root, Window.class).size());

        Set<Expression> inWindow = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Expression window : AstWalk.findAll(root, Window.class)) {
            inWindow.addAll(AstWalk.findAll(window, AggFunc.class));
        }
        int aggregate = 0;
        for (Expression agg : AstWalk.findAll(root, AggFunc.class)) {
            if (!inWindow.contains(agg)) {
                aggregate++;
            }
        }
        counts.put("aggregate", aggregate);

        int hasLimit = AstWalk.findAll(root, Limit.class, Fetch.class).size();
        for (Expression node : AstWalk.findAll(root, Column.class)) {
            if ("ROWNUM".equalsIgnoreCase(nameOf((Column) node))) {
                hasLimit++;
            }
        }
        counts.put("has_limit", hasLimit);

        for (Expression exists : AstWalk.findAll(root, Exists.class)) {
            boolean negated = exists.parent() instanceof Not;
            counts.merge(negated ? "not_exists" : "exists", 1, Integer::sum);
            cat.merge(negated ? "NOT_EXISTS" : "EXISTS", 1, Integer::sum);
        }
        for (Expression in : AstWalk.findAll(root, In.class)) {
            boolean negated = in.parent() instanceof Not;
            counts.merge(negated ? "not_in" : "in_pred", 1, Integer::sum);
            if (AstWalk.has(in, Select.class)) {
                cat.merge((negated ? "NOT_IN" : "IN") + ":SUBQ", 1, Integer::sum);
            }
        }
        for (Expression function : AstWalk.findAll(root, Func.class)) {
            if (function instanceof AggFunc || inWindow.contains(function) || isRegexpLike(function)) {
                continue;
            }
            if (AstWalk.has(function, Column.class)) {
                counts.merge("func_on_col", 1, Integer::sum);
            }
        }
        for (Expression arithmetic : AstWalk.findAll(root, Add.class, Sub.class, Mul.class, Div.class,
                IntDiv.class)) {
            if (AstWalk.has(arithmetic, Column.class)) {
                counts.merge(ARITH_ON_COL, 1, Integer::sum);
            }
        }
        for (Expression concat : AstWalk.findAll(root, DPipe.class)) {
            if (!(concat.parent() instanceof DPipe) && AstWalk.has(concat, Column.class)) {
                counts.merge(CONCAT_ON_COL, 1, Integer::sum);
            }
        }
        for (Expression node : AstWalk.findAll(root, Anonymous.class)) {
            if (!isRegexpLike(node)) {
                continue;
            }
            counts.merge(REGEX, 1, Integer::sum);
            Expression pattern = regexPattern(node);
            if (pattern instanceof Literal literal) {
                counts.merge("regex_backref", countOccurrences(literal.value(), "\\1"), Integer::sum);
            }
            cat.merge("REGEXP" + (get(counts, "regex_backref") > 0 ? ":BACKREF" : ""), 1, Integer::sum);
        }
    }

    // ── 술어: 분류·조인 토큰 ──────────────────────────────────────────

    private static void collectPredicates(Expression root, Set<Expression> outerRefs, Resolver resolver,
                                          Map<String, Integer> counts, Map<String, Integer> cat,
                                          Set<String> joinTokens) {
        for (Expression node : AstWalk.findAll(root, join(CMPS, Between.class, Like.class))) {
            String correlated = referencesOuter(node, outerRefs) ? ":CORR" : "";
            Set<String> aliases = new LinkedHashSet<>();
            for (Expression columnNode : AstWalk.findAll(node, Column.class)) {
                String qualifier = ((Column) columnNode).qualifier();
                aliases.add(qualifier == null || qualifier.isEmpty() ? UNQUALIFIED : qualifier);
            }
            String crossRelation = aliases.size() > 1 ? ":XREL" : "";

            if (node instanceof Like like) {
                classifyLike(like, crossRelation, correlated, resolver, counts, cat, joinTokens);
            } else {
                classifyComparison(node, crossRelation, correlated, resolver, cat, joinTokens);
            }
        }
    }

    private static void classifyLike(Like like, String crossRelation, String correlated, Resolver resolver,
                                     Map<String, Integer> counts, Map<String, Integer> cat,
                                     Set<String> joinTokens) {
        String klass = likeClass(like.right());
        String patternKind = AstWalk.has(like.right(), Column.class) ? "PAT-COL" : "PAT-CONST";
        cat.merge("LIKE:" + klass + ":" + patternKind + crossRelation + correlated, 1, Integer::sum);
        counts.merge("like", 1, Integer::sum);
        if ("SUFFIX".equals(klass) || "CONTAINS".equals(klass)) {
            counts.merge(LEADING_WILDCARD_LIKE, 1, Integer::sum);
        }
        if (!crossRelation.isEmpty()) {
            counts.merge(NUM_LIKE_JOINS, 1, Integer::sum);
            joinTokens.add("LIKEJOIN:" + klass + ":" + resolver.columnTokens(like));
        }
    }

    private static void classifyComparison(Expression node, String crossRelation, String correlated,
                                           Resolver resolver, Map<String, Integer> cat,
                                           Set<String> joinTokens) {
        String operator;
        List<String> kinds = new ArrayList<>();
        if (node instanceof Between between) {
            operator = "BETWEEN";
            kinds.add(operandKind(between.node("this")));
            kinds.add("CONST");
        } else {
            operator = node instanceof EQ ? "EQ" : node instanceof NEQ ? "NEQ" : "INEQ";
            kinds.add(operandKind(node.node("this")));
            kinds.add(operandKind(node.node("expression")));
        }
        Collections.sort(kinds);
        cat.merge("CMP:" + operator + ":" + String.join("-", kinds) + crossRelation + correlated,
                1, Integer::sum);

        if (kinds.equals(List.of("COL", "COL")) && !crossRelation.isEmpty()) {
            joinTokens.add(operator + ":" + resolver.columnTokens(node));
        }
        if ("EQ".equals(operator) && kinds.equals(List.of("COL", "CONST")) && crossRelation.isEmpty()) {
            Expression literal = AstWalk.find(node, Literal.class);
            if (AstWalk.has(node, Column.class) && literal != null) {
                // 통계가 없으므로 리터럴의 정체를 해시로 남긴다 — 값 자체는 싣지 않는다.
                cat.merge("LIT:" + md5Prefix(((Literal) literal).value()), 1, Integer::sum);
            }
        }
    }

    private static void collectColumns(Expression root, Resolver resolver, Set<String> columns) {
        for (Expression node : AstWalk.findAll(root, Column.class)) {
            Column column = (Column) node;
            if (!"ROWNUM".equalsIgnoreCase(nameOf(column))) {
                columns.add(resolver.columnName(column));
            }
        }
    }

    // ── 조인 개수 ─────────────────────────────────────────────────────

    private static void collectJoins(Expression root, Map<String, Integer> counts) {
        for (Expression node : AstWalk.findAll(root, Join.class)) {
            Join joinNode = (Join) node;
            counts.merge("num_joins", 1, Integer::sum);
            Expression on = joinNode.on();
            if ("CROSS".equalsIgnoreCase(joinNode.string("kind")) || on == null) {
                counts.merge(NUM_CROSS_JOINS, 1, Integer::sum);
                continue;
            }
            List<Expression> equalities = new ArrayList<>();
            for (Expression eq : AstWalk.findAll(on, EQ.class)) {
                if (distinctQualifiers(eq) > 1) {
                    equalities.add(eq);
                }
            }
            boolean likes = !AstWalk.findAll(on, Like.class).isEmpty();
            boolean inequalities = !AstWalk.findAll(on, INEQS).isEmpty();
            if (!likes && !equalities.isEmpty()) {
                counts.merge("num_equi_joins", 1, Integer::sum);
            }
            if (inequalities) {
                counts.merge("num_nonequi_joins", 1, Integer::sum);
            }
        }
    }

    // ── 이름 해소 ─────────────────────────────────────────────────────

    /** 별칭·단일 테이블 규약으로 컬럼이 어느 테이블의 것인지 정한다. */
    private record Resolver(Map<String, String> aliasToTable, Set<String> tables) {

        String tableOf(Column column) {
            String qualifier = column.qualifier();
            if (qualifier != null && !qualifier.isEmpty()) {
                return aliasToTable.getOrDefault(qualifier, qualifier);
            }
            return tables.size() == 1 ? tables.iterator().next() : UNKNOWN_TABLE;
        }

        String columnName(Column column) {
            return tableOf(column) + "." + nameOf(column);
        }

        /** 술어가 짚는 컬럼들의 정렬된 {@code 테이블.컬럼} 토큰 — 조인 동일성의 이름. */
        String columnTokens(Expression predicate) {
            List<String> names = new ArrayList<>();
            for (Expression node : AstWalk.findAll(predicate, Column.class)) {
                names.add(columnName((Column) node));
            }
            Collections.sort(names);
            return String.join("~", names);
        }
    }

    private record Defining(Select select, int depth) {
    }

    /** 이 컬럼의 관계를 정의하는 SELECT 와, 거기까지 넘은 SELECT 경계 수. */
    private static Defining definingSelect(Column column) {
        Select select = column.findAncestor(Select.class).orElse(null);
        String qualifier = column.qualifier();
        boolean qualified = qualifier != null && !qualifier.isEmpty();
        int depth = 0;
        while (select != null) {
            Map<String, String> sources = sources(select);
            if ((qualified && sources.containsKey(qualifier)) || (!qualified && !sources.isEmpty())) {
                return new Defining(select, depth);
            }
            select = select.findAncestor(Select.class).orElse(null);
            depth++;
        }
        return new Defining(null, 0);
    }

    /** 이 SELECT 의 FROM/JOIN 이 <b>직접</b> 정의하는 관계 별칭(중첩은 제 몫이다). */
    static Map<String, String> sources(Select select) {
        Map<String, String> out = new LinkedHashMap<>();
        List<Expression> relations = new ArrayList<>();
        From from = select.from();
        if (from != null && from.node("this") != null) {
            relations.add(from.node("this"));
        }
        for (Expression join : select.joins()) {
            Expression target = ((Join) join).target();
            if (target != null) {
                relations.add(target);
            }
        }
        for (Expression relation : relations) {
            if (relation instanceof Table table) {
                out.put(nullToEmpty(table.aliasOrName()), nullToEmpty(table.name()));
            } else if (relation instanceof Subquery subquery) {
                String alias = aliasOf(subquery);
                out.put(alias.isEmpty() ? ANONYMOUS_RELATION : alias, DERIVED);
            }
        }
        return out;
    }

    private static int selectDepth(Expression select) {
        int depth = 0;
        for (Expression at = select.findAncestor(Select.class).orElse(null);
             at != null;
             at = at.findAncestor(Select.class).orElse(null)) {
            depth++;
        }
        return depth;
    }

    private static String correlationKind(Select select) {
        if (select.findAncestor(Exists.class).isPresent()) {
            return "CORRELATED_EXISTS";
        }
        if (select.findAncestor(In.class).isPresent()) {
            return "CORRELATED_IN";
        }
        return "CORRELATED_SCALAR_SUBQUERY";
    }

    private static boolean referencesOuter(Expression predicate, Set<Expression> outerRefs) {
        for (Expression column : AstWalk.findAll(predicate, Column.class)) {
            if (outerRefs.contains(column)) {
                return true;
            }
        }
        return false;
    }

    // ── 술어 조각 ─────────────────────────────────────────────────────

    /** 피연산자가 컬럼인가 상수인가 서브질의인가 함수로 감싼 컬럼인가. */
    private static String operandKind(Expression operand) {
        if (operand == null) {
            return "CONST";
        }
        if (operand instanceof Column) {
            return "COL";
        }
        if (operand instanceof Literal
                || (!AstWalk.has(operand, Column.class) && !AstWalk.has(operand, Select.class))) {
            return "CONST";
        }
        if (AstWalk.has(operand, Select.class)) {
            return "SUBQ";
        }
        return "FCOL";
    }

    private static List<Expression> concatParts(Expression node) {
        if (node instanceof DPipe pipe) {
            List<Expression> parts = new ArrayList<>(concatParts(pipe.left()));
            parts.addAll(concatParts(pipe.right()));
            return parts;
        }
        return List.of(node);
    }

    /** LIKE 패턴의 갈래 — 선행 와일드카드가 있으면 인덱스가 죽는다. */
    private static String likeClass(Expression pattern) {
        if (pattern == null) {
            return "DYN";
        }
        List<Expression> parts = concatParts(pattern);
        if (parts.size() == 1 && parts.get(0) instanceof Literal literal) {
            String text = nullToEmpty(literal.value());
            boolean lead = text.startsWith("%");
            boolean trail = text.endsWith("%");
            if (lead && trail) {
                return "CONTAINS";
            }
            if (lead) {
                return "SUFFIX";
            }
            if (trail) {
                return "PREFIX";
            }
            return text.contains("%") ? "INFIX" : "EXACT";
        }
        boolean lead = parts.get(0) instanceof Literal first && nullToEmpty(first.value()).startsWith("%");
        boolean trail = parts.get(parts.size() - 1) instanceof Literal last
                && nullToEmpty(last.value()).endsWith("%");
        if (lead && trail) {
            return "CONTAINS";
        }
        if (trail) {
            return "PREFIX";
        }
        if (lead) {
            return "SUFFIX";
        }
        return "DYN";
    }

    private static int distinctQualifiers(Expression predicate) {
        Set<String> qualifiers = new LinkedHashSet<>();
        for (Expression node : AstWalk.findAll(predicate, Column.class)) {
            String qualifier = ((Column) node).qualifier();
            qualifiers.add(qualifier == null ? "" : qualifier);
        }
        return qualifiers.size();
    }

    // ── 잡동사니 ──────────────────────────────────────────────────────

    /**
     * {@code REGEXP_LIKE} 를 이름으로 알아본다.
     *
     * <p>상류 파서는 이것을 클래스로 승격해 두었고 우리 파서는 승격표에 두지 않아 이름만 든
     * 함수로 남는다. 승격표를 이것 때문에 늘리지 않는다 — 늘리면 재생성이 철자를 건드리는 자리가
     * 하나 늘고, 그건 이 백엔드가 요구할 일이 아니다. <b>여기서 이름으로 알아보면 판정이 오늘과
     * 같아진다</b>: 정규식은 위험 등급 하나이고, 이것을 놓치면 그 등급이 늘 0 이 되어 느린 증거의
     * 자격 판정이 조용히 달라진다.
     */
    static boolean isRegexpLike(Expression node) {
        return node instanceof Anonymous anonymous && REGEXP_LIKE.equalsIgnoreCase(anonymous.string("this"));
    }

    /** {@code REGEXP_LIKE(col, pattern)} 의 둘째 인자. */
    private static Expression regexPattern(Expression node) {
        List<Expression> arguments = node.list("expressions");
        return arguments.size() >= 2 ? arguments.get(1) : null;
    }

    private static int countOccurrences(String text, String needle) {
        if (text == null || text.isEmpty()) {
            return 0;
        }
        int found = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            found++;
        }
        return found;
    }

    /**
     * ⚠️ 두 자리 다 캐스트가 아니라 타입 확인이다 — 파서가 여기에 무엇을 싣는지는 <b>파서의
     * 사정</b>이고(별칭 자리에 {@code Anonymous} 가 온 적이 있다), 여기서 터지면 이름을 못 읽는
     * 대신 <b>정상 질의가 fail-closed 로 막힌다</b>. 모르는 모양은 "별칭 없음"으로 읽는다.
     */
    private static String aliasOf(Expression node) {
        if (!(node.node("alias") instanceof TableAlias alias)) {
            return "";
        }
        return alias.node("this") instanceof Identifier identifier ? nullToEmpty(identifier.name()) : "";
    }

    private static String md5Prefix(String value) {
        try {
            byte[] hash = MessageDigest.getInstance("MD5")
                    .digest(nullToEmpty(value).getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(6);
            for (int at = 0; at < 3; at++) {
                hex.append(String.format(Locale.ROOT, "%02x", hash[at]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("MD5 가 없는 JRE", e);
        }
    }

    static int get(Map<String, Integer> counter, String key) {
        Integer value = counter.get(key);
        return value == null ? 0 : value;
    }

    /**
     * {@code t.*} 의 주 자식은 식별자가 아니라 별표다 — 이름을 물으면 캐스트가 터진다.
     * 이름 없는 컬럼 참조는 빈 이름으로 센다.
     */
    private static String nameOf(Column column) {
        return column.arg("this") instanceof Identifier identifier ? nullToEmpty(identifier.name()) : "";
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    @SafeVarargs
    private static Class<? extends Expression>[] join(Class<? extends Expression>[] head,
                                                      Class<? extends Expression>... rest) {
        Class<? extends Expression>[] all = Arrays.copyOf(head, head.length + rest.length);
        System.arraycopy(rest, 0, all, head.length, rest.length);
        return all;
    }
}
