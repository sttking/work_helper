package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.federation.AssemblyFunctionCall;
import com.daquv.quvi.sqlast.AstDump;
import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.FunctionCatalog;
import com.daquv.quvi.sqlast.Scope;
import com.daquv.quvi.sqlast.ScopeBuilder;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Between;
import com.daquv.quvi.sqlast.exp.BooleanLiteral;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Connect;
import com.daquv.quvi.sqlast.exp.EQ;
import com.daquv.quvi.sqlast.exp.Except;
import com.daquv.quvi.sqlast.exp.Fetch;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.GT;
import com.daquv.quvi.sqlast.exp.GTE;
import com.daquv.quvi.sqlast.exp.Group;
import com.daquv.quvi.sqlast.exp.Having;
import com.daquv.quvi.sqlast.exp.ILike;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.In;
import com.daquv.quvi.sqlast.exp.Is;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.LT;
import com.daquv.quvi.sqlast.exp.LTE;
import com.daquv.quvi.sqlast.exp.Like;
import com.daquv.quvi.sqlast.exp.Limit;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.NEQ;
import com.daquv.quvi.sqlast.exp.Null;
import com.daquv.quvi.sqlast.exp.Order;
import com.daquv.quvi.sqlast.exp.Ordered;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Pivot;
import com.daquv.quvi.sqlast.exp.Qualify;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableSample;
import com.daquv.quvi.sqlast.exp.Top;
import com.daquv.quvi.sqlast.exp.Where;
import com.daquv.quvi.sqlast.exp.Window;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

/**
 * 최외곽 SELECT 를 절별로 쪼갠 <b>표시용 파생</b> — "지표 / 조건 / 분류 기준 / 정렬 기준 / 개수 제한".
 *
 * <p>SQL 이 정본이고 이건 파생이다. 틀리거나 비어도 실행·결과가 달라지면 안 되므로 호출부가
 * non-fatal 로 감싼다. 쪼개지 못한 것이 남으면 {@code partial} 로 <b>명시 신호</b>를 남긴다 —
 * 조용한 부분 표시는 금지다.
 *
 * <p><b>다만 "못 쪼갠다" 와 "안 보인다" 는 다르다.</b> 집합 연산의 갈래는 {@code set_operation.
 * branches} 로 전부 싣고, 끌어올리면 뜻이 변하는 안쪽 조건은 {@code scoped_filters} 로 자리
 * 이름과 함께 싣는다. 조건 목록에 섞으면 거짓말이지만, 빼 버리면 사용자가 확인하려던 조건이
 * 딱지 하나만 남기고 사라진다.
 *
 * <p><b>{@code deep} 은 표시용이 아니라 판정 신호다.</b> 라벨 freeze 게이트가 소비한다. 서브쿼리
 * 래핑 스타일에서는 집계가 안쪽 스코프에 숨어 5 버킷에 안 잡히므로, 모든 SELECT 를 열거해
 * 집계 시그니처와 식-내부 어휘를 따로 싣는다.
 *
 * <p><b>원문을 되찍지 않는다.</b> 분류되지 않은 자리({@code raw_sql})와 상수식 값은 <b>원문에서
 * 잘라</b> 싣는다 — 표시의 목적이 "고객이 쓴 것을 정직하게 보이기" 라, 우리 표기로 다시 쓴
 * 문자열은 그 목적에 어긋난다. 식이 같은지 판정할 때도 문자열이 아니라 구조로 본다.
 */
@Slf4j
public final class ClauseBreakdown {

    /** 끌어올림 재귀 상한. 서로 참조하는 파생 테이블에서 끝나지 않는 것을 막는다. */
    private static final int LIFT_MAX_DEPTH = 5;

    /** 최외곽 SELECT 를 찾아 내려갈 때의 상한. */
    private static final int OUTER_MAX_DEPTH = 10;

    /** {@code 5 < col} 처럼 컬럼이 우변일 때 표시 방향을 지키려고 뒤집는다. */
    private static final Map<String, String> MIRRORED = Map.of(
            "GT", "LT", "GTE", "LTE", "LT", "GT", "LTE", "GTE");

    /** 술어를 담는 절 — 회계의 분모를 세는 자리와 줍는 자리가 같은 목록을 봐야 한다. */
    /** {@code source_table} 에 붙여 쓴 schema. 쓰지 않았으면 없다. 응답에는 싣지 않는다. */
    public static final String SOURCE_SCHEMA = "source_schema";
    static final List<String> PREDICATE_CLAUSES = List.of("where", "prewhere", "having", "qualify");

    private static final List<String> COUNTED_BUCKETS =
            List.of("metrics", "filters", "group_by", "order_by", "scoped_filters");

    private final String sql;

    /**
     * <b>표시 자리에 실린 술어 리프</b>(node 동일성). 글자가 같아도 다른 조건이라 텍스트로 세지
     * 않는다. {@code deep}(판정 신호)은 여기 들어오지 않는다 — 회계는 사용자가 읽는 자리만 센다.
     */
    private final Set<Expression> accounted = Collections.newSetFromMap(new IdentityHashMap<>());

    /** 원문 조각으로 나간 자리. 그 아래 술어는 조각 안에 글자 그대로 보이므로 이미 실린 것이다. */
    private final Set<Expression> rawFragments = Collections.newSetFromMap(new IdentityHashMap<>());

    /** SELECT 노드 → 그 블록의 scope. 컬럼의 한정자(별칭)를 실테이블로 푸는 데 쓴다. */
    private Map<Expression, Scope> scopes = Map.of();
    private boolean withSourceSchema;

    private Dialect dialect;

    private ClauseBreakdown(String sql) {
        this.sql = sql;
    }

    /**
     * @param features {@code has_cte}·{@code has_union}·{@code has_subquery} — {@code partial} 판정 재료
     * @return 쪼갤 것이 하나도 없으면 {@code null}
     */
    public static Map<String, Object> extract(String sql, Expression parsed, Dialect dialect,
                                              Map<String, Boolean> features) {
        return new ClauseBreakdown(sql).build(parsed, dialect, features);
    }

    /** {@link #extract} 에 {@link #SOURCE_SCHEMA} 를 더한 것 — 이름을 접는 쪽만 읽고, 내보내기 전에 뺀다. */
    static Map<String, Object> extractWithSourceSchema(String sql, Expression parsed, Dialect dialect,
                                                       Map<String, Boolean> features) {
        ClauseBreakdown breakdown = new ClauseBreakdown(sql);
        breakdown.withSourceSchema = true;
        return breakdown.build(parsed, dialect, features);
    }

    /**
     * 쓰기 문장(UPDATE·DELETE·MERGE)이 닿는 행의 조건 — 읽기 조건과 같은 항목 모양이고, 술어 하나가 꼭 한 자리에 선다.
     * {@code predicate} 의 span 은 {@code sql} 기준이어야 한다.
     */
    static List<Map<String, Object>> predicates(String sql, Expression predicate, String clause) {
        List<Map<String, Object>> out = new ArrayList<>();
        new ClauseBreakdown(sql).walkPredicate(predicate, clause, out);
        return out;
    }

    /** 값 자리 하나의 표시 텍스트 — 문자열 리터럴은 따옴표를 벗기고, 그 밖은 원문 식이다. */
    static String valueSource(String sql, Expression node) {
        return node instanceof Literal literal && literal.isString() ? literal.value() : new ClauseBreakdown(sql).source(node);
    }

    private Map<String, Object> build(Expression parsed, Dialect dialect, Map<String, Boolean> features) {
        Expression root = unwrapQuery(parsed);
        SetChain chain = root instanceof SetOperation setOperation ? setChain(setOperation) : null;
        List<Expression> branches = chain == null ? List.of() : chain.branches();
        Select outer = chain == null
                ? (root instanceof Select select ? select : null)
                : (branches.get(0) instanceof Select select ? select : null);
        if (outer == null) {
            return null;
        }

        scopes = scopeIndex(parsed, dialect);
        this.dialect = dialect;
        Map<String, Object> result = buckets(outer);
        if (result == null) {
            return null;
        }
        List<Expression> outerWindows = rowWindows(parsed);

        boolean combined = root instanceof SetOperation;
        putRowWindow(result, combined ? rowWindows(chain.operands().get(0)) : outerWindows, aliasMap(outer));
        if (combined) {
            // 집합 연산에 걸린 ORDER BY·LIMIT 은 갈래가 아니라 합쳐진 결과 전체의 것이다 —
            // 첫 갈래에서 읽으면 "상위 10 개" 가 표에서 사라지거나 엉뚱한 갈래의 것이 실린다.
            putRowWindow(result, outerWindows, aliasMap(outer));
            result.put("set_operation", setOperation((SetOperation) root, outerWindows, chain, outer));
        }
        // 갈래 버킷까지 다 만든 뒤라야 "아직 아무 자리도 못 얻은 술어" 가 확정된다.
        placeSwept(result, parsed, branches);

        result.put("coverage", coverageOf(result, parsed));
        result.put("partial", flag(features, "has_cte") || flag(features, "has_union")
                || flag(features, "has_subquery") || combined
                || rowsSelectedOutsidePredicates(parsed)
                || result.containsKey("scoped_filters")
                || outerWindows.stream().anyMatch(ClauseBreakdown::rowWindowUnstated)
                || branches.stream().anyMatch(ClauseBreakdown::rowWindowUnstated));
        Map<String, Object> deep = deepTrace(parsed);
        if (deep != null) {
            result.put("deep", deep);
        }
        return result;
    }

    /**
     * 한 SELECT 의 5 버킷. 집합 연산이면 갈래마다 한 벌씩 나온다.
     *
     * @return 쪼갤 것이 하나도 없으면 {@code null}
     */
    private Map<String, Object> buckets(Select outer) {
        List<Map<String, Object>> metrics = metrics(outer, false);

        List<Map<String, Object>> filters = new ArrayList<>();
        List<Map<String, Object>> scoped = new ArrayList<>();
        walkPredicate(predicateOf(outer, "where"), "where", filters);
        // ClickHouse PREWHERE 는 WHERE 와 똑같이 행을 거른다 — 읽는 컬럼을 줄이는 순서 힌트일 뿐이라 같은 자리에 둔다.
        walkPredicate(predicateOf(outer, "prewhere"), "prewhere", filters);
        // QUALIFY 는 윈도 결과를 거른다. 빠뜨리면 표가 "조건 없음" 으로 읽히는데 실제로는
        // 행이 걸러지는 의미 변조라 반드시 동행한다.
        walkPredicate(predicateOf(outer, "qualify"), "qualify", filters);
        liftInheritedFilters(outer, filters, scoped);
        walkPredicate(predicateOf(outer, "having"), "having", filters);

        List<Map<String, Object>> groupBy = groupBy(outer, true);
        List<Map<String, Object>> orderBy = orderBy(outer, aliasMap(outer));
        Integer limit = limit(outer);

        if (metrics.isEmpty() && filters.isEmpty() && scoped.isEmpty() && groupBy.isEmpty()
                && orderBy.isEmpty() && limit == null) {
            return null;
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("metrics", metrics);
        result.put("filters", filters);
        result.put("group_by", groupBy);
        result.put("order_by", orderBy);
        putLimit(result, outer);
        // SELECT DISTINCT 는 "고유 값만" 이라 행이 접힌다 — 안 실으면 표가 원 질의를 대표하지 못한다.
        // 바깥이 SELECT DISTINCT 층 위에서 읽어도 같다 — 세는 것이 접힌 행이다.
        if (outer.arg("distinct") != null || ColumnOrigin.readsCollapsedLayer(scopes.get(outer))) {
            result.put("distinct", true);
        }
        if (!scoped.isEmpty()) {
            result.put("scoped_filters", scoped);
        }
        return result;
    }

    /**
     * 갈래를 <b>전부</b> 싣는다. 첫 갈래만 쪼개고 나머지를 {@code partial} 로 미루면 "2025 년치도
     * 함께 본다" 가 표에서 통째로 사라진다 — 조용한 부분 표시다.
     *
     * <p>{@code branches[0]} 은 최외곽 5 버킷과 같은 내용이다. 갈래를 모르는 소비자는 평평한
     * 버킷을 계속 읽고, 아는 소비자만 이 키를 본다.
     */
    private Map<String, Object> setOperation(SetOperation node, List<Expression> windows, SetChain chain,
                                             Select first) {
        List<Map<String, Object>> rendered = new ArrayList<>();
        for (int index = 0; index < chain.branches().size(); index++) {
            Expression branch = chain.branches().get(index);
            if (branch instanceof Select select) {
                Map<String, Object> bucket = buckets(select);
                bucket = bucket == null ? new LinkedHashMap<>() : bucket;
                putRowWindow(bucket, rowWindows(chain.operands().get(index)), aliasMap(select));
                rendered.add(bucket);
                continue;
            }
            // 차례로 읽을 수 없는 안쪽 집합 연산 — 원문 조각 하나로 싣고, 그 안의 술어는 조각에 글자 그대로 보인다.
            Map<String, Object> raw = new LinkedHashMap<>();
            raw.put("raw_sql", source(branch));
            rawFragments.add(branch);
            rendered.add(raw);
        }
        AliasMap aliases = aliasMap(first);
        // combinations[i] 는 갈래 i+1 을 그때까지 합친 결과에 잇는 연산이다. 연산을 사슬 전체에 하나만 실으면
        // `A UNION ALL B EXCEPT C` 의 B 가 빼는 쪽으로 읽힌다.
        List<Map<String, Object>> combinations = new ArrayList<>();
        for (int index = 0; index < chain.joins().size(); index++) {
            SetOperation join = chain.joins().get(index);
            Map<String, Object> combination = new LinkedHashMap<>();
            combination.put("op", setOperationName(join));
            combination.put("all", !join.flag("distinct"));
            // 안쪽 집합 연산에 걸린 정렬·개수 제한은 그때까지 합친 결과의 것이다 — 갈래에도 맨 끝 결과에도 없다.
            List<Expression> closed = chain.closed().get(index);
            if (closed != null) {
                combination.put("order_by", List.of());
                combination.put("limit", null);
                putRowWindow(combination, closed, aliases);
            }
            combinations.add(combination);
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("op", setOperationName(node));
        result.put("all", !node.flag("distinct"));
        result.put("branches", rendered);
        result.put("combinations", combinations);
        // 합친 결과 전체의 정렬·개수 제한 — 평평한 버킷은 이것으로 덮여 첫 갈래 자기 것을 잃으므로 여기
        // 따로 둔다. 없어도 키는 싣는다: 소비자가 이 키를 모르는 옛 payload 와 구별한다.
        Expression ordering = orderingLayer(windows);
        result.put("order_by", ordering != null ? orderBy(ordering, aliases) : List.of());
        Expression limiting = limitLayer(windows);
        result.put("limit", limiting != null ? limit(limiting) : null);
        return result;
    }

    /**
     * 연산자 <b>코드값</b>. 표시 문자열이 아니라 소비자가 분기하는 값이라 대문자로 정규화한다 —
     * 원문 철자를 그대로 싣는 자리({@code raw_sql}·값)와 규칙이 다른 것은 그 때문이다.
     * 원문이 {@code MINUS} 였으면 낱말은 그대로 둔다({@code EXCEPT} 로 바꿔 적지 않는다).
     */
    private static String setOperationName(SetOperation node) {
        String written = node.string("op");
        if (written != null && !written.isBlank()) {
            return written.toUpperCase(Locale.ROOT);
        }
        return switch (node.kind()) {
            case "Union" -> "UNION";
            case "Intersect" -> "INTERSECT";
            case "Except" -> "EXCEPT";
            default -> node.kind().toUpperCase(Locale.ROOT);
        };
    }

    private static boolean flag(Map<String, Boolean> features, String key) {
        return features != null && Boolean.TRUE.equals(features.get(key));
    }

    // -- 최외곽 --------------------------------------------------------

    /** 감싼 괄호·서브쿼리만 벗긴다 — 집합 연산은 남긴다. 갈래는 버리는 것이 아니라 세는 것이다. */
    private static Expression unwrapQuery(Expression parsed) {
        Expression node = parsed;
        for (int step = 0; step < OUTER_MAX_DEPTH
                && (node instanceof Subquery || node instanceof Paren); step++) {
            node = node.node("this");
        }
        return node;
    }

    /**
     * 집합 연산을 실행 순서대로 읽은 갈래 — {@code joins[i]} 가 갈래 i+1 을 그때까지 합친 결과에 잇는다.
     * {@code closed[i]} 는 그 잇기로 끝나는 안쪽 집합 연산이 자기·감싼 괄호에 가진 정렬·개수 제한 층(없으면 null).
     * 갈래는 SELECT 이거나, 차례로 읽을 수 없어 원문 조각으로 실을 node 다. {@code operands[i]} 는 갈래 i 를
     * 괄호까지 적힌 그대로다.
     */
    private record SetChain(List<Expression> branches, List<Expression> operands, List<SetOperation> joins,
                            List<List<Expression>> closed) {
    }

    private static SetChain setChain(SetOperation root) {
        SetChain chain = new SetChain(new ArrayList<>(), new ArrayList<>(), new ArrayList<>(), new ArrayList<>());
        readLeftDeep(root, List.of(), chain);
        return chain;
    }

    // 집합 연산은 왼쪽부터 묶인다 — 왼쪽 안의 집합 연산은 연산자가 달라도 "그때까지 합친 결과" 라 차례로 편다.
    // 갈래마다 한 겹이라 깊이로 끊으면 갈래가 많은 질의의 첫 갈래를 잃는다 — 트리 깊이는 파서가 이미 막는다.
    private static void readLeftDeep(SetOperation node, List<Expression> windows, SetChain chain) {
        Expression left = unwrapQuery(node.left());
        if (left instanceof SetOperation inner) {
            readLeftDeep(inner, rowWindows(node.left()), chain);
        } else {
            chain.branches().add(left instanceof Select ? left : node.left());
            chain.operands().add(node.left());
        }
        appendRight(node.right(), node, chain);
        if (!windows.isEmpty()) {
            chain.closed().set(chain.closed().size() - 1, windows);
        }
    }

    /**
     * 오른쪽 안의 집합 연산은 괄호로 먼저 묶인 것이라 차례로 펴면 뜻이 바뀐다
     * ({@code A EXCEPT (B UNION C)}). 바깥과 같은 연산·같은 ALL 이고 결합법칙이 서는 연산(UNION·INTERSECT)
     * 이며 자기 정렬·개수 제한이 없을 때만 편다. 나머지는 통째로 한 갈래다.
     */
    private static void appendRight(Expression right, SetOperation join, SetChain chain) {
        Expression at = unwrapQuery(right);
        if (at instanceof SetOperation inner && regroupable(join, inner) && rowWindows(right).isEmpty()) {
            appendRight(inner.left(), join, chain);
            appendRight(inner.right(), inner, chain);
            return;
        }
        chain.branches().add(at instanceof Select ? at : right);
        chain.operands().add(right);
        chain.joins().add(join);
        chain.closed().add(null);
    }

    private static boolean regroupable(SetOperation outer, SetOperation inner) {
        return !(outer instanceof Except || inner instanceof Except)
                && setOperationName(outer).equals(setOperationName(inner))
                && outer.flag("distinct") == inner.flag("distinct");
    }

    /**
     * 질의와 그것을 감싼 괄호 층 가운데 정렬·개수 제한을 가진 것, 바깥 층부터. 괄호 밖에 붙은 ORDER BY·LIMIT 은
     * 파서가 괄호 node 에 싣는다 — 괄호를 벗기며 버리면 {@code (…) LIMIT 10} 의 상위 10 개가 표에서 사라진다.
     */
    private static List<Expression> rowWindows(Expression query) {
        List<Expression> layers = new ArrayList<>();
        Expression node = query;
        for (int step = 0; node != null; step++) {
            if (hasRowWindow(node)) {
                layers.add(node);
            }
            if (step >= OUTER_MAX_DEPTH || !(node instanceof Subquery || node instanceof Paren)) {
                break;
            }
            node = node.node("this");
        }
        return layers;
    }

    // 결과를 정하는 것은 바깥 층이다 — 정렬과 개수 제한 각각 가장 바깥 층의 것이 덮는다.
    private void putRowWindow(Map<String, Object> into, List<Expression> layers, AliasMap aliases) {
        Expression ordering = orderingLayer(layers);
        if (ordering != null) {
            into.put("order_by", orderBy(ordering, aliases));
        }
        Expression limiting = limitLayer(layers);
        if (limiting != null) {
            putLimit(into, limiting);
        }
    }

    private static Expression orderingLayer(List<Expression> layers) {
        return layers.stream().filter(layer -> layer.node("order") != null).findFirst().orElse(null);
    }

    private static Expression limitLayer(List<Expression> layers) {
        return layers.stream().filter(ClauseBreakdown::hasRowLimit).findFirst().orElse(null);
    }

    private static boolean hasRowWindow(Expression query) {
        return query.node("order") != null || hasRowLimit(query) || query.node("offset") != null;
    }

    /** 집합 연산 트리의 잎 SELECT 들. 집합 연산이 아니면 빈 목록. */
    private static List<Select> setBranches(Expression node) {
        if (!(node instanceof SetOperation)) {
            return List.of();
        }
        List<Select> branches = new ArrayList<>();
        collectBranches(node, branches, 0);
        return branches;
    }

    private static void collectBranches(Expression node, List<Select> out, int depth) {
        if (node == null || depth > OUTER_MAX_DEPTH) {
            return;
        }
        Expression at = unwrapQuery(node);
        if (at instanceof SetOperation setOperation) {
            collectBranches(setOperation.left(), out, depth + 1);
            collectBranches(setOperation.right(), out, depth + 1);
        } else if (at instanceof Select select) {
            out.add(select);
        }
    }

    /**
     * 계층 질의(START WITH·CONNECT BY), 소스의 표본 추출(TABLESAMPLE)과 PIVOT·UNPIVOT 은 술어가 아니지만 <b>읽는 행을
     * 바꾼다</b>(PIVOT 은 집계하고 IN 목록의 값만 남긴다) — 표에 자리가 없으니 부분적이라는 신호라도 남겨야 "조건 없음" 으로 읽히지 않는다.
     */
    private static boolean rowsSelectedOutsidePredicates(Expression parsed) {
        return !parsed.findAll(Connect.class).isEmpty() || !parsed.findAll(TableSample.class).isEmpty()
                || !parsed.findAll(Pivot.class).isEmpty();
    }

    private static Expression predicateOf(Select select, String clause) {
        Expression wrapper = select.node(clause);
        return wrapper == null ? null : wrapper.node("this");
    }

    // -- 조건 ----------------------------------------------------------

    /**
     * <b>AND 만 쪼갠다.</b> OR·NOT 을 쪼개면 접속·부정의 의미가 표에서 사라진다 — 그런 node 는
     * 통째로 {@code raw_sql} 한 줄이 된다. (비교 자리 순회기({@code ComparisonSites})와 달리 여기는 의미 보존이 먼저다.)
     */
    private void walkPredicate(Expression node, String clause, List<Map<String, Object>> out) {
        walkPredicate(node, clause, out, true);
    }

    /**
     * @param account 이 산출이 <b>표시 자리</b>인가. {@code deep} 은 판정 신호라 회계에 넣지
     *        않는다 — 넣으면 화면에서 사라진 술어까지 "실렸다" 로 세어 항등식이 무의미해진다
     */
    private void walkPredicate(Expression node, String clause, List<Map<String, Object>> out,
                               boolean account) {
        if (node == null) {
            return;
        }
        if (node instanceof Paren) {
            walkPredicate(node.node("this"), clause, out, account);
            return;
        }
        if (node instanceof And) {
            walkPredicate(node.node("this"), clause, out, account);
            walkPredicate(node.node("expression"), clause, out, account);
            return;
        }
        Map<String, Object> entry = classifyLeaf(node);
        if (entry == null) {
            entry = new LinkedHashMap<>();
            entry.put("raw_sql", source(node));
            attachColumnRefs(entry, node);
            if (account) {
                rawFragments.add(node);
            }
        }
        if (account) {
            accounted.add(node);
        }
        entry.put("clause", clause);
        out.add(entry);
    }

    private Map<String, Object> classifyLeaf(Expression node) {
        String op = binaryOp(node);
        if (op != null && node.node("escape") != null) {
            return null;  // ESCAPE 를 버리면 `'%10!%'` 가 "10! 포함" 으로 읽힌다 — 뜻은 "10% 로 끝남"
        }
        if (op != null) {
            Expression left = node.node("this");
            Expression right = node.node("expression");
            Column column;
            Expression value;
            if (left instanceof Column typed) {
                column = typed;
                value = right;
            } else if (right instanceof Column typed) {
                if (op.equals("LIKE") || op.equals("ILIKE")) {
                    return null;  // `'X' LIKE col` — 뒤집으면 뜻이 달라진다
                }
                column = typed;
                value = left;
                op = MIRRORED.getOrDefault(op, op);
            } else {
                return null;
            }
            Value text = valueText(value);
            if (text == null) {
                return null;
            }
            Map<String, Object> entry = columnEntry(column, op, List.of(text.text()));
            if (text.expression()) {
                entry.put("expr_literals", List.of(0));
            }
            return entry;
        }

        if (node instanceof In in) {
            if (!(in.node("this") instanceof Column column) || in.node("query") != null) {
                return null;
            }
            List<Expression> values = in.list("expressions");
            if (values.isEmpty()) {
                return null;
            }
            List<String> literals = new ArrayList<>();
            List<Integer> expressionIndexes = new ArrayList<>();
            for (int index = 0; index < values.size(); index++) {
                Value text = valueText(values.get(index));
                if (text == null) {
                    return null;
                }
                literals.add(text.text());
                if (text.expression()) {
                    expressionIndexes.add(index);
                }
            }
            Map<String, Object> entry = columnEntry(column, "IN", literals);
            if (!expressionIndexes.isEmpty()) {
                entry.put("expr_literals", expressionIndexes);
            }
            return entry;
        }

        if (node instanceof Between between) {
            if (!(between.node("this") instanceof Column column)) {
                return null;
            }
            Value low = valueText(between.node("low"));
            Value high = valueText(between.node("high"));
            if (low == null || high == null) {
                return null;
            }
            Map<String, Object> entry = columnEntry(column, "BETWEEN",
                    List.of(low.text(), high.text()));
            List<Integer> expressionIndexes = new ArrayList<>();
            if (low.expression()) {
                expressionIndexes.add(0);
            }
            if (high.expression()) {
                expressionIndexes.add(1);
            }
            if (!expressionIndexes.isEmpty()) {
                entry.put("expr_literals", expressionIndexes);
            }
            return entry;
        }

        if (node instanceof Is is && is.left() instanceof Column column
                && is.right() instanceof Null) {
            return columnEntry(column, "IS_NULL", List.of());
        }
        return null;
    }

    private static String binaryOp(Expression node) {
        // ILike 를 Like 보다 먼저 본다 — 표시가 두 연산자를 가른다.
        if (node instanceof EQ) return "EQ";
        if (node instanceof NEQ) return "NEQ";
        if (node instanceof GTE) return "GTE";
        if (node instanceof GT) return "GT";
        if (node instanceof LTE) return "LTE";
        if (node instanceof LT) return "LT";
        if (node instanceof ILike) return "ILIKE";
        if (node instanceof Like) return "LIKE";
        return null;
    }

    /**
     * 원문 조각이 된 자리가 <b>짚은 컬럼</b>. 술어 하나가 통째로 raw 가 되면 그 안의 컬럼까지
     * 한글 라벨을 잃는다 — {@code dt <= TO_DATE(other,'fmt')} 처럼 한쪽이 식이기만 해도 그렇다.
     * 엔트리 자체의 {@code column}/{@code table} 과 같은 키를 쓴다: 라벨 데코가 같은 경로로 읽는다.
     */
    private void attachColumnRefs(Map<String, Object> entry, Expression node) {
        List<Map<String, Object>> refs = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Column column : node.findAll(Column.class)) {
            String name = column.name();
            if (name == null || name.isBlank() || "*".equals(name)) {
                continue;
            }
            String qualifier = column.qualifier();
            if (!seen.add((qualifier == null ? "" : qualifier.toLowerCase(Locale.ROOT))
                    + "\t" + name.toLowerCase(Locale.ROOT))) {
                continue;
            }
            Map<String, Object> ref = new LinkedHashMap<>();
            ref.put("column", name);
            ref.put("table", qualifier);
            putSource(ref, column);
            refs.add(ref);
        }
        if (!refs.isEmpty()) {
            entry.put("columns", refs);
        }
    }

    private Map<String, Object> columnEntry(Column column, String op, List<String> literals) {
        Map<String, Object> entry = new LinkedHashMap<>();
        entry.put("column", column.name());
        entry.put("table", column.qualifier());
        putSource(entry, column);
        entry.put("op", op);
        entry.put("literals", literals);
        return entry;
    }

    /**
     * 컬럼이 실제로 읽는 테이블({@code source_table}). {@code table} 은 SQL 에 적힌 한정자(별칭)라
     * 라벨 사전의 테이블 축으로 찾을 수 없다 — 같은 컬럼명이 여러 테이블에 있으면 이름만으로는
     * 엉뚱한 테이블의 라벨이 붙는다. 파생 테이블이 별칭을 붙여 내보냈으면 원본 컬럼명이
     * {@code source_column} 으로 함께 실린다. 단정하지 못하면 아무것도 싣지 않는다.
     */
    private void putSource(Map<String, Object> entry, Column column) {
        Scope scope = scopeOf(column);
        ColumnOrigin.TableOrigin origin = scope == null || column.name() == null
                ? null : ColumnOrigin.tableOf(scope, column.qualifier(), column.name());
        if (origin == null) {
            return;
        }
        entry.put("source_table", origin.table().name());
        String schema = withSourceSchema ? SqlReferences.TableName.of(origin.table()).schema() : null;
        if (schema != null) {
            entry.put(SOURCE_SCHEMA, schema);
        }
        if (!origin.column().equalsIgnoreCase(column.name())) {
            entry.put("source_column", origin.column());
        }
    }

    private Scope scopeOf(Expression node) {
        for (Expression at = node.parent(); at != null; at = at.parent()) {
            if (at instanceof Select) {
                return scopes.get(at);
            }
        }
        return null;
    }

    private static Map<Expression, Scope> scopeIndex(Expression parsed, Dialect dialect) {
        Map<Expression, Scope> index = new IdentityHashMap<>();
        try {
            ScopeBuilder.build(parsed, dialect).ifPresent(root -> {
                for (Scope scope : root.traverse()) {
                    index.put(scope.expression(), scope);
                }
            });
        } catch (RuntimeException e) {
            // 소속은 라벨을 고르는 보조 정보다 — 못 풀었다고 분해 전체를 잃으면 안 된다.
            // 다만 이름만으로 고른 라벨은 동명 컬럼에서 틀리므로 조용히 넘기지 않는다.
            log.warn("절 분해 이름 해소 실패 — 소속(source_table) 없이 분해한다", e);
            return Map.of();
        }
        return index;
    }

    /** @param expression 단순 리터럴이 아니라 상수식이다 — 값이 아니라 SQL 조각이라는 표시 */
    private record Value(String text, boolean expression) {
    }

    /**
     * 값 자리의 표시 텍스트. 컬럼·서브쿼리·집계·윈도 호출이 섞이면 {@code null} — 행이나 그룹마다 달라지는 값이라
     * 표에 값으로 적을 수 없고, 호출자가 {@code raw_sql} 로 물러난다.
     *
     * <p>문자열 리터럴은 따옴표를 벗겨서, 그 밖은 <b>원문 그대로</b> 싣는다.
     */
    private Value valueText(Expression node) {
        if (node == null) {
            return null;
        }
        if (!node.findAll(Column.class).isEmpty() || !node.findAll(Select.class).isEmpty()) {
            return null;
        }
        // COUNT(*) OVER () * 0.1 에는 컬럼이 없지만 상수가 아니다 — 따로 떼어 평가하면 한 행짜리 집합의 값(0.1)이 나와,
        // 돈 SQL 이 비교한 값과 다른 숫자가 조건에 적힌다.
        if (node.walk().stream().anyMatch(at -> at instanceof Window || FunctionCatalog.isAggregate(at))) {
            return null;
        }
        if (node instanceof Literal literal) {
            return new Value(literal.isString() ? literal.value() : source(node), false);
        }
        if (node instanceof BooleanLiteral || node instanceof Null) {
            return new Value(source(node), false);
        }
        // EXPRESSION('이름') 은 상수식이 아니라 에이전트 어휘다 — 실제로 돈 것은 펼친 본문이고 그 본문엔 컬럼이 있을 수
        // 있다. 상수식으로 표시하면 돌지 않은 SQL 이 고객 DB 로 간다.
        if (node.walk().stream().anyMatch(ExpressionCalls::isCall)) {
            return new Value(source(node), false);
        }
        return new Value(evaluatedSource(node), true);
    }

    /**
     * 상수식 자리의 텍스트 — 호출자가 이 텍스트 그대로 사용자 DB 에서 평가하므로, 방금 돈 SQL 의 부분식이어야 한다.
     *
     * <p>공백을 접은 한 줄이 원문 식과 다른 SQL 이 되는 자리에서는 접지 않고 원문 구간을 그대로 싣는다 — 주석이 있으면
     * 줄 주석이 그 뒤의 식과 평가 SELECT 를 삼키고, 따옴표 안 공백을 접으면 값이 바뀐다. 주석 여부는 원문 글자로만 보니
     * 문자열 안의 {@code --}·{@code #} 도 주석으로 치지만, 그쪽으로 틀리면 한 줄로 접히지 않을 뿐이다.
     */
    private String evaluatedSource(Expression node) {
        if (node == null || !node.hasSpan()) {
            return "";
        }
        String raw = sql.substring(node.start(), node.end());
        if (raw.contains("--") || raw.contains("/*") || raw.indexOf('#') >= 0) {
            return raw;
        }
        for (Expression part : node.walk()) {
            String quoted = part instanceof Literal literal ? literal.value()
                    : part instanceof Identifier identifier ? identifier.name() : null;
            if (quoted != null && !WHITESPACE_RUN.matcher(quoted).replaceAll(" ").equals(quoted)) {
                return raw;
            }
        }
        return source(node);
    }

    /**
     * 원문에서 잘라 온다 — 되찍으면 고객이 쓴 표기가 우리 표기로 바뀐다.
     *
     * <p>다만 공백은 접는다. 이 값들은 표의 한 칸에 들어가는 <b>한 줄</b>이라, 여러 줄에 걸쳐
     * 쓴 식을 그대로 실으면 줄바꿈과 들여쓰기가 칸 안으로 따라 들어간다.
     */
    private String source(Expression node) {
        if (node == null || !node.hasSpan()) {
            return "";
        }
        return WHITESPACE_RUN.matcher(sql.substring(node.start(), node.end())).replaceAll(" ").trim();
    }

    private static final Pattern WHITESPACE_RUN = Pattern.compile("\\s+");

    // -- 지표 ----------------------------------------------------------

    /** @param withShape 함수 하나가 꼭대기에 있지 않은 집계에 {@code shape} 를 싣는다 — deep 에서만 쓴다 */
    private List<Map<String, Object>> metrics(Select outer, boolean withShape) {
        List<Map<String, Object>> items = new ArrayList<>();
        for (Expression projection : outer.projections()) {
            if (projection instanceof Star
                    || (projection instanceof Column column && column.node("this") instanceof Star)) {
                Map<String, Object> star = new LinkedHashMap<>();
                star.put("name", "*");
                star.put("aggregated", false);
                items.add(star);
                continue;
            }

            String name;
            Expression inner;
            if (projection instanceof Alias alias) {
                name = SelectAliasTrace.aliasNameOf(alias);
                inner = alias.node("this");
            } else if (projection instanceof Column column) {
                name = column.name();
                inner = column;
            } else {
                // 별칭 없는 함수식 — 원문 표기를 그대로 이름으로 쓴다.
                name = source(projection);
                inner = projection;
            }
            if (name == null || name.isBlank()) {
                continue;
            }

            String function = aggregateName(inner);
            String sourceColumn = SelectAliasTrace.sourceColumnOf(inner);
            boolean aggregated = SelectAliasTrace.isAggregatedValue(inner) || function != null;
            if (withShape && !aggregated) {
                // 되짚기는 연산자에서 멈춰 SUM(a)/SUM(b) 를 집계로 보지 않는다. 표에는 그대로 두고 판정 신호에서만 센다.
                List<Expression> calls = new ArrayList<>();
                collectCalls(inner, calls);
                aggregated = !calls.isEmpty();
            }

            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("name", name);
            entry.put("aggregated", aggregated);
            if (function != null) {
                entry.put("func", function);
            } else if (withShape && aggregated) {
                // ROUND(SUM(x))·SUM(a)/SUM(b)·SUM(x) OVER (…) 는 꼭대기에 집계 함수가 없다. 모양이 없으면 집계 시그니처가
                // 비어 다의성 가드가 이 alias 를 세지 못한다.
                entry.put("shape", shapeOf(inner));
            }
            // 바깥이 안쪽 층의 값을 이름으로 집어 읽기만 해도 그 값의 DISTINCT·프레임은 그대로 따라온다.
            Expression value = passedThroughValue(inner);
            List<Expression> valueCalls = new ArrayList<>();
            collectCalls(value, valueCalls);
            // 둘 이상이면 한 호출의 DISTINCT·프레임을 지표의 것으로 적을 수 없다 — 식을 원문 그대로 곁에 싣는다.
            Expression call = valueCalls.size() == 1 ? valueCalls.get(0) : null;
            if (valueCalls.size() > 1
                    && valueCalls.stream().anyMatch(at -> at instanceof Window || hasDistinctArgument(at))) {
                String written = source(value);
                // 별칭 없는 식은 이름이 이미 그 원문이다.
                if (!written.isEmpty() && !written.equals(name)) {
                    entry.put("raw_sql", written);
                    if (!withShape) {
                        rawFragments.add(value);
                    }
                }
            }
            // COUNT(DISTINCT x) 가 COUNT(x) 로 읽히면 가짓수가 행 수로 둔갑한다.
            if (call != null && hasDistinctArgument(call)) {
                entry.put("distinct", true);
            }
            // 프레임을 빠뜨리면 이동합계가 단순합계로 읽힌다 — 값이 다른데 표는 멀쩡해 보인다.
            if (call instanceof Window window) {
                entry.put("window", windowOf(window));
            }
            if (sourceColumn != null && !sourceColumn.equals(name)) {
                entry.put("source_column", sourceColumn);
            } else if (sourceColumn == null) {
                // 한 column 으로 거슬러 가지 못한 식(COUNT(*)·column 끼리의 산술)은 짚은 column 들을 싣는다 — 짚은 것이
                // 없어도 빈 목록으로. 질문 묶음 키가 이 칸이 있는지로 "이름이 곧 원 column" 과 "이름은 별칭일 뿐" 을 가른다.
                attachColumnRefs(entry, inner);
                entry.putIfAbsent("columns", List.of());
            }
            // 이름을 바꾸지 않고 컬럼을 그대로 내보낸 지표만 소속을 싣는다 — 별칭이 붙었으면 그 이름은 원 컬럼의 이름이 아니다.
            if (inner instanceof Column column && !(column.node("this") instanceof Star)
                    && name.equalsIgnoreCase(column.name())) {
                putSource(entry, column);
            }
            items.add(entry);
        }
        return items;
    }

    /**
     * 값을 만드는 집계·윈도 호출 — 식 꼭대기가 아니어도 된다({@code ROUND(AVG(x) OVER (…), 1)},
     * {@code COALESCE(SUM(DISTINCT x), 0)}).
     */
    private void collectCalls(Expression node, List<Expression> into) {
        if (node instanceof Window || aggregateName(node) != null) {
            into.add(node);
            return;
        }
        // 식 안의 서브쿼리는 다른 층의 값이다.
        if (node instanceof Select || node instanceof Subquery) {
            return;
        }
        for (Expression child : node.children()) {
            collectCalls(child, into);
        }
    }

    /** 컬럼 그대로 지나온 값이면 안쪽에서 그 값을 계산한 식, 아니면 {@code node} 자신. */
    private Expression passedThroughValue(Expression node) {
        if (!(node instanceof Column column) || column.node("this") instanceof Star) {
            return node;
        }
        Scope scope = scopeOf(column);
        Expression computed = scope == null || column.name() == null
                ? null : ColumnOrigin.computed(scope, column.qualifier(), column.name());
        return computed != null ? computed : node;
    }

    /**
     * 식의 뼈대 — column 은 {@code C}, 리터럴은 {@code L} 로 지운 함수·연산자 트리({@code ROUND(SUM(C),L)}).
     *
     * <p>column 이름을 지우는 것은 그것이 시그니처의 source 칸이라서다 — 여기 쓴 이름은 semantic 이름으로 접히지 않아,
     * 물리 이름과 semantic 이름으로 쓴 한 집계가 두 모양이 된다. 문자열 리터럴은 식-지문이 따로 든다.
     */
    private String shapeOf(Expression node) {
        if (node == null) {
            return "";
        }
        if (node instanceof Paren paren) {
            return shapeOf(paren.node("this"));
        }
        if (node instanceof Column) {
            return "C";
        }
        if (node instanceof Literal) {
            return "L";
        }
        // 식 안의 서브쿼리는 다른 층의 값이다.
        if (node instanceof Select || node instanceof Subquery) {
            return "Q";
        }
        String head = aggregateName(node);
        if (head == null) {
            String written = node instanceof Anonymous anonymous ? anonymous.string("this") : null;
            head = (written != null ? written : node.kind()).toUpperCase(Locale.ROOT);
        }
        List<Expression> children = node.children();
        if (children.isEmpty()) {
            return head;
        }
        StringBuilder out = new StringBuilder(head).append('(');
        for (int i = 0; i < children.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(shapeOf(children.get(i)));
        }
        return out.append(')').toString();
    }

    private String aggregateName(Expression node) {
        if (!FunctionCatalog.isAggregate(node)) {
            return null;
        }
        String name = node instanceof Anonymous anonymous
                ? anonymous.string("this") : writtenName(node);
        return name == null ? null : name.toUpperCase(Locale.ROOT);
    }

    /**
     * 윈도 표기 — <b>프레임까지</b>. {@code func} 없이 프레임만 실리는 경우가 있다(원문에서
     * 함수 이름을 잘라내지 못한 자리). 없는 것을 지어내지 않는다.
     */
    private Map<String, Object> windowOf(Window window) {
        Map<String, Object> spec = new LinkedHashMap<>();
        String function = writtenFunctionName(window.node("this"));
        if (function != null) {
            spec.put("func", function);
        }
        Expression frame = window.node("spec");
        if (frame != null) {
            spec.put("frame", source(frame));
        }
        return spec;
    }

    private static boolean hasDistinctArgument(Expression node) {
        return FunctionCatalog.hasDistinctArgument(node instanceof Window window ? window.node("this") : node);
    }

    /** 원문에 적힌 함수 이름. 원문에서 못 잘라내면 {@code null} — node 이름으로 지어내지 않는다. */
    private String writtenFunctionName(Expression node) {
        if (node == null) {
            return null;
        }
        String text = source(node);
        int paren = text.indexOf('(');
        if (paren <= 0) {
            return null;
        }
        String written = text.substring(0, paren).trim();
        return written.isEmpty() ? null : written.toUpperCase(Locale.ROOT);
    }

    /**
     * 승격된 함수가 <b>원문에 어떻게 적혔는지</b>. node 종류로 되찍으면 {@code STDDEV_SAMP} 가
     * {@code STDDEVSAMP} 가 된다 — 밑줄은 우리가 클래스 이름을 지으며 잃은 것이지 고객이 쓰지
     * 않은 것이 아니고, 이 값은 집계 시그니처의 절반이라 철자가 달라지면 다른 지표가 된다.
     */
    private String writtenName(Expression node) {
        String text = source(node);
        int paren = text.indexOf('(');
        String written = paren > 0 ? text.substring(0, paren).trim() : "";
        return written.isEmpty() ? node.kind() : written;
    }

    // -- 분류·정렬 기준 -------------------------------------------------

    /**
     * 최외곽 SELECT 의 별칭 재료 — GROUP BY·ORDER BY 가 SELECT 항목을 <b>식으로 다시 쓰거나</b>
     * 별칭으로 자기참조하거나 별칭 없이 투영한 컬럼을 그대로 부르는 것을 표시 컬럼으로 정규화한다.
     *
     * <p>식이 같은지는 <b>구조로</b> 본다(정규 덤프를 키로). 생성 문자열로 비교하면 표기 정규화에
     * 기대게 되고, 그 정규화가 곧 우리가 없애려는 재생성이다.
     */
    private record AliasMap(Map<String, String> byStructure, Set<String> names, Set<String> unqualifiedColumns,
                            Set<String> qualifiedColumns) {
    }

    private static AliasMap aliasMap(Select outer) {
        Map<String, String> byStructure = new LinkedHashMap<>();
        Set<String> names = new LinkedHashSet<>();
        Set<String> unqualifiedColumns = new LinkedHashSet<>();
        Set<String> qualifiedColumns = new LinkedHashSet<>();
        for (Expression projection : outer.projections()) {
            // 별칭 없이 투영한 컬럼도 결과 컬럼이다 — 빠뜨리면 지표 칸은 결과 Column Label, 분류·정렬 칸은
            // Semantic Layer 라벨을 받아 한 표에서 같은 컬럼이 두 이름으로 불린다.
            if (projection instanceof Column column && !(column.node("this") instanceof Star)
                    && column.name() != null && !column.name().isBlank()) {
                names.add(column.name().toLowerCase(Locale.ROOT));
                if (column.qualifier() == null) {
                    unqualifiedColumns.add(column.name().toLowerCase(Locale.ROOT));
                } else {
                    qualifiedColumns.add(column.qualifier().toLowerCase(Locale.ROOT)
                            + "\t" + column.name().toLowerCase(Locale.ROOT));
                }
                continue;
            }
            if (!(projection instanceof Alias alias)) {
                continue;
            }
            String name = SelectAliasTrace.aliasNameOf(alias);
            if (name == null || name.isBlank()) {
                continue;
            }
            names.add(name.toLowerCase(Locale.ROOT));
            Expression inner = alias.node("this");
            if (inner != null && !(inner instanceof Column)) {
                byStructure.putIfAbsent(AstDump.of(inner), name);
            }
        }
        return new AliasMap(byStructure, names, unqualifiedColumns, qualifiedColumns);
    }

    /**
     * @param account 이 산출이 <b>표시 자리</b>인가 — 조건의 원문 조각과 같은 규칙이다. 키를 통째로
     *        원문으로 실으면 그 안의 술어(서브쿼리의 WHERE 등)는 이미 글자 그대로 보이므로, 스윕이
     *        {@code inner} 로 한 번 더 싣지 않게 원문 조각으로 등록한다
     */
    private Map<String, Object> groupingItem(Expression node, AliasMap aliases, boolean account) {
        Map<String, Object> entry = new LinkedHashMap<>();
        if (node instanceof Column column) {
            entry.put("column", column.name());
            entry.put("table", column.qualifier());
            if (projected(column, aliases)) {
                entry.put("from_select", true);
            } else {
                putSource(entry, column);
            }
            return entry;
        }
        String alias = node == null ? null : aliases.byStructure().get(AstDump.of(node));
        if (alias != null) {
            entry.put("column", alias);
            entry.put("table", null);
            entry.put("from_select", true);
            return entry;
        }
        entry.put("raw_sql", source(node));
        if (node != null) {
            attachColumnRefs(entry, node);
            if (account) {
                rawFragments.add(node);
            }
        }
        return entry;
    }

    private static boolean projected(Column column, AliasMap aliases) {
        if (column.name() == null) {
            return false;
        }
        String name = column.name().toLowerCase(Locale.ROOT);
        if (column.qualifier() == null) {
            return aliases.names().contains(name);
        }
        // 한정자 없이 투영한 컬럼은 한정자 붙여 불러도 같은 컬럼이다. 별칭 이름(names 에만 있음)은 해당 없다 —
        // GROUP BY t.ym 의 table 컬럼은 별칭 ym 의 자기참조가 아니다.
        return aliases.unqualifiedColumns().contains(name)
                || aliases.qualifiedColumns().contains(column.qualifier().toLowerCase(Locale.ROOT) + "\t" + name);
    }

    private List<Map<String, Object>> groupBy(Select outer, boolean account) {
        Group group = (Group) outer.node("group");
        if (group == null) {
            return List.of();
        }
        AliasMap aliases = aliasMap(outer);
        List<Map<String, Object>> items = new ArrayList<>();
        for (Expression key : group.list("expressions")) {
            items.add(groupingItem(key, aliases, account));
        }
        // 소계 축은 평범한 키로 펴면 소계·총계 행이 표에서 사라진다 — 원문 그대로 싣는다.
        for (String extension : List.of("rollup", "cube", "grouping_sets")) {
            for (Expression node : group.list(extension)) {
                items.add(groupingItem(node, aliases, account));
            }
        }
        if (group.flag("totals")) {
            Map<String, Object> totals = new LinkedHashMap<>();
            totals.put("raw_sql", "WITH TOTALS");
            items.add(totals);
        }
        return items;
    }

    /**
     * @param query 정렬을 든 node. 집합 연산에 걸린 ORDER BY 는 갈래가 아니라 <b>결과 전체</b>의
     *        것이라 최외곽이 SELECT 가 아닐 수 있다
     * @param aliases 표시 이름의 출처 — 결과 헤더를 정하는 첫 갈래의 별칭
     */
    private List<Map<String, Object>> orderBy(Expression query, AliasMap aliases) {
        Order order = (Order) query.node("order");
        if (order == null) {
            return List.of();
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Expression item : order.list("expressions")) {
            Expression target = item instanceof Ordered ordered ? ordered.node("this") : item;
            boolean descending = item instanceof Ordered ordered && ordered.flag("desc");
            Map<String, Object> entry = groupingItem(target, aliases, true);
            entry.put("direction", descending ? "DESC" : "ASC");
            items.add(entry);
        }
        return items;
    }

    private static Integer limit(Expression query) {
        Expression count = rowCount(query);
        while (count instanceof Paren paren) {
            count = paren.node("this");
        }
        if (count instanceof Literal literal && !literal.isString()) {
            try {
                return Integer.valueOf(literal.value());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /** 행 수 제한의 개수 — LIMIT·FETCH·TOP 어느 철자든. 개수 하나로 행 수가 정해지지 않는 꼴이면 {@code null}. */
    private static Expression rowCount(Expression query) {
        if (query.node("limit") instanceof Limit limit) {
            // ClickHouse LIMIT n BY — 그룹마다 n 행이다.
            return limit.arg("by") == null ? limit.node("expression") : null;
        }
        if (query.node("fetch") instanceof Fetch fetch) {
            return fetch.flag("percent") || fetch.flag("withTies") ? null : fetch.node("count");
        }
        if (query.node("top") instanceof Top top) {
            return top.flag("percent") || top.flag("withTies") || top.node("start") != null
                    ? null : top.node("this");
        }
        return null;
    }

    // 개수가 숫자 하나로 읽히지 않아도 제한은 있다 — limit 이 비면 "제한 없음" 과 갈리지 않아 질의 유형이 순위를 놓친다.
    private static void putLimit(Map<String, Object> into, Expression query) {
        Integer limit = limit(query);
        into.put("limit", limit);
        if (limit == null && hasRowLimit(query)) {
            into.put("limit_unstated", true);
        } else {
            into.remove("limit_unstated");
        }
    }

    private static boolean hasRowLimit(Expression query) {
        return query.node("limit") != null || query.node("fetch") != null || query.node("top") != null;
    }

    /**
     * 표의 개수 제한이 실행된 행 범위를 다 말하지 못하는가 — 건너뛴 행(OFFSET)이 있거나, 제한이 있는데
     * 숫자 하나로 읽히지 않는다(비율·동률 포함·그룹별·식). 표는 "상위 n" 만 그리므로 그대로 두면
     * 11–20위가 상위 10 으로 읽힌다.
     */
    private static boolean rowWindowUnstated(Expression query) {
        return query.node("offset") != null || (hasRowLimit(query) && limit(query) == null);
    }

    // -- 안쪽 조건 끌어올리기 --------------------------------------------

    /**
     * <b>필수(non-nullable) 소스</b>를 재귀로 내려가며 안쪽 WHERE 를 조건 목록에 흡수한다.
     * 끌어올린 WHERE 는 집계 이전 필터라 출력의 모든 행·그룹에 참이다 — 의미가 보존된다.
     *
     * <p>끌어올리면 뜻이 변하는 자리(표본·윈도 층, outer join 의 nullable 측, 집합 연산 갈래)의
     * WHERE 는 <b>버리지 않고</b> {@code scoped} 로 따로 모은다. 조건 목록에 올리면 "이 조건으로
     * 걸러진 결과" 라고 거짓말하지만, 없애면 사용자가 확인하려던 조건이 {@code partial} 딱지
     * 하나만 남기고 통째로 사라진다 — 어느 자리라서 부분적인지는 {@code scope} 가 말한다.
     */
    private void liftInheritedFilters(Select outer, List<Map<String, Object>> out,
                                      List<Map<String, Object>> scoped) {
        Set<Select> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        seen.add(outer);
        // 끌어올린 층 — "들렀다" 가 아니라 "그 WHERE 를 조건 목록이 가져갔다" 는 뜻이다.
        Set<Select> taken = Collections.newSetFromMap(new IdentityHashMap<>());
        taken.add(outer);
        // 한 CTE 를 필수 자리와 부분 자리(nullable·표본·집합 갈래) 둘 다에서 쓰면 그 WHERE 는 부분 자리의
        // 행에는 걸리지 않은 것처럼 읽힌다 — 필수 경유로도 끌어올리지 않고 부분 자리의 이름으로 따로 둔다.
        Map<Select, String> partlyUsed = new IdentityHashMap<>();
        markPartialUses(outer, null, partlyUsed, Collections.newSetFromMap(new IdentityHashMap<>()),
                Collections.newSetFromMap(new IdentityHashMap<>()), 1);
        descend(outer, partlyUsed, seen, taken, out, 1);

        Set<Select> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        visited.add(outer);
        gatherScoped(outer, null, partlyUsed, taken, visited, scoped, 1);
    }

    /**
     * 부분 자리에서 참조되는 층 → 그 자리의 scope 이름(처음 만난 것).
     *
     * @param inherited 이미 부분 스코프 안이면 그 이름, 아니면 {@code null}
     */
    private void markPartialUses(Select select, String inherited, Map<Select, String> partlyUsed,
                                 Set<Select> walkedRequired, Set<Select> walkedPartial, int depth) {
        if (depth > LIFT_MAX_DEPTH) {
            return;
        }
        List<Expression> required = requiredSources(select);
        for (Expression source : allSources(select)) {
            for (Select branch : setBranches(unwrapQuery(source))) {
                markPartialUses(branch, "set_branch", partlyUsed, walkedRequired, walkedPartial, depth + 1);
            }
            Select inner = resolveSource(source);
            if (inner == null) {
                continue;
            }
            String scope = inherited != null ? inherited : contains(required, source) ? null : "nullable";
            if (scope != null) {
                partlyUsed.putIfAbsent(inner, scope);
            }
            String below = scope != null ? scope : canLiftThrough(inner) ? null : "sampled";
            if ((below == null ? walkedRequired : walkedPartial).add(inner)) {
                markPartialUses(inner, below, partlyUsed, walkedRequired, walkedPartial, depth + 1);
            }
        }
    }

    private void descend(Select select, Map<Select, String> partlyUsed,
                         Set<Select> seen, Set<Select> taken, List<Map<String, Object>> out, int depth) {
        if (depth > LIFT_MAX_DEPTH) {
            return;
        }
        for (Expression source : requiredSources(select)) {
            Select inner = resolveSource(source);
            if (inner == null || partlyUsed.containsKey(inner) || !seen.add(inner) || !canLiftThrough(inner)) {
                continue;
            }
            taken.add(inner);
            walkPredicate(predicateOf(inner, "where"), "where", out);
            walkPredicate(predicateOf(inner, "prewhere"), "prewhere", out);
            descend(inner, partlyUsed, seen, taken, out, depth + 1);
        }
    }

    /**
     * 끌어올림이 가져가지 못한 층의 WHERE 를 자리 이름과 함께 줍는다.
     *
     * <p>끌어올린 층은 자기 WHERE 를 이미 조건 목록에 냈으므로 <b>지나쳐 아래로만</b> 내려간다 —
     * 그 층 아래의 nullable 자리가 여기서 잡힌다. 한 번 부분 스코프에 들어가면 그 아래는 전부
     * 같은 이름을 물려받는다: 위가 일부 행에만 참이면 아래도 그렇다.
     *
     * @param inherited 이미 부분 스코프 안이면 그 이름, 아니면 {@code null}
     */
    private void gatherScoped(Select select, String inherited,
                              Map<Select, String> partlyUsed, Set<Select> taken, Set<Select> visited,
                              List<Map<String, Object>> scoped, int depth) {
        if (depth > LIFT_MAX_DEPTH) {
            return;
        }
        List<Expression> required = requiredSources(select);
        for (Expression source : allSources(select)) {
            // 집합 연산 몸통 — 어느 갈래의 조건도 출력 전체에 참이 아니다.
            for (Select branch : setBranches(unwrapQuery(source))) {
                if (visited.add(branch)) {
                    collectScopedPredicates(branch, "set_branch", scoped);
                    gatherScoped(branch, "set_branch", partlyUsed, taken, visited, scoped, depth + 1);
                }
            }
            Select inner = resolveSource(source);
            if (inner == null || !visited.add(inner)) {
                continue;
            }
            String scope = inherited;
            if (scope == null) {
                if (taken.contains(inner)) {
                    gatherScoped(inner, null, partlyUsed, taken, visited, scoped, depth + 1);
                    continue;
                }
                scope = !contains(required, source) ? "nullable"
                        : canLiftThrough(inner) ? partlyUsed.getOrDefault(inner, "sampled") : "sampled";
            }
            collectScopedPredicates(inner, scope, scoped);
            gatherScoped(inner, scope, partlyUsed, taken, visited, scoped, depth + 1);
        }
    }

    /**
     * 이 층의 조건 전부 — WHERE 만이 아니라 HAVING·QUALIFY 도. 안쪽 층의 집계 뒤 조건은 어차피
     * 조건 목록에 못 올라가는데, 여기서도 안 주우면 그대로 사라진다.
     */
    private void collectScopedPredicates(Select select, String scope,
                                         List<Map<String, Object>> scoped) {
        List<Map<String, Object>> here = new ArrayList<>();
        for (String clause : PREDICATE_CLAUSES) {
            walkPredicate(predicateOf(select, clause), clause, here);
        }
        for (Map<String, Object> entry : here) {
            entry.put("scope", scope);
            scoped.add(entry);
        }
    }

    // -- 회계 — 술어는 조용히 사라지지 않는다 --------------------------------

    /**
     * 어느 자리에도 안 실린 술어를 마지막으로 줍는다. <b>이 스윕이 회계 항등식의 보증이다</b> —
     * 위의 경로들(끌어올림·부분 수집)은 FROM/JOIN 을 타고 닿는 층만 본다. 값 계산 안쪽의 서브쿼리,
     * 몸통을 고르지 못한 CTE, 그리고 <b>앞으로 생길 모양</b>은 그 그물 밖이다.
     *
     * <p>다섯 개를 고치는 대신 형태를 막는 자리다: 못 닿는 술어가 생겨도 사라지지 않고 여기로
     * 떨어진다. 왜 부분적인지 정확히 댈 수 없어 자리 이름은 {@code inner} 로 남는다.
     */
    private void sweepUnaccounted(Expression parsed, BiConsumer<Expression, Map<String, Object>> sink) {
        for (Select select : parsed.findAll(Select.class)) {
            for (String clause : PREDICATE_CLAUSES) {
                List<Map<String, Object>> here = new ArrayList<>();
                walkRemaining(predicateOf(select, clause), clause, here);
                for (Map<String, Object> entry : here) {
                    entry.put("scope", "inner");
                    sink.accept(select, entry);
                }
            }
        }
    }

    /**
     * 스윕이 주운 술어를 <b>화면이 그리는 자리</b>에 둔다. 집합 연산은 평평한 버킷이 아니라 갈래
     * 버킷으로 그려지므로, 술어가 든 갈래의 {@code scoped_filters} 에 싣는다. 어느 갈래에도 안
     * 든 것(갈래 밖 CTE 몸통 등)은 첫 갈래에 싣는다 — 첫 갈래는 평평한 버킷과 같은 내용이라 함께 간다.
     */
    private void placeSwept(Map<String, Object> result, Expression parsed, List<Expression> branches) {
        List<Map<String, Object>> branchBuckets = renderedBranches(result);
        List<List<Map<String, Object>>> perBranch = new ArrayList<>();
        for (int index = 0; index < branchBuckets.size(); index++) {
            perBranch.add(new ArrayList<>());
        }
        List<Map<String, Object>> flat = new ArrayList<>();
        BiConsumer<Expression, Map<String, Object>> place = (at, entry) -> {
            int index = perBranch.isEmpty() ? -1 : branchIndexOf(at, branches);
            if (index < 0) {
                flat.add(entry);
                return;
            }
            perBranch.get(index).add(entry);
            if (index == 0) {
                flat.add(entry);
            }
        };
        // 스윕 전에 조각으로 세워야 입력의 술어를 다시 줍지 않고, 싣는 것은 스윕 뒤라야 스윕이 통째로 실은 술어 안의 호출을 또 싣지 않는다.
        List<Anonymous> fitCalls = fitCalls(parsed);
        rawFragments.addAll(fitCalls);
        sweepUnaccounted(parsed, place);
        keepFitCallsRaw(fitCalls, place);
        appendScoped(result, flat);
        for (int index = 0; index < perBranch.size(); index++) {
            appendScoped(branchBuckets.get(index), perBranch.get(index));
        }
    }

    /**
     * 분석 함수 호출({@code LOGISTIC_FIT(…)} 등)은 어느 버킷으로도 풀리지 않는다 — 무엇을 어느 행으로 계산했는지가
     * 인자에 있으므로 호출을 원문 조각 하나로 싣는다.
     */
    private void keepFitCallsRaw(List<Anonymous> calls, BiConsumer<Expression, Map<String, Object>> sink) {
        for (Anonymous call : calls) {
            if (insideRawFragment(call)) {
                continue;
            }
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("raw_sql", source(call));
            // 입력만 본다 — `y = 'k'` 로 적은 인자의 이름은 컬럼이 아니다.
            attachColumnRefs(entry, call.list("expressions").get(0));
            entry.put("scope", "inner");
            sink.accept(call, entry);
        }
    }

    private static List<Anonymous> fitCalls(Expression parsed) {
        List<Anonymous> calls = new ArrayList<>();
        for (Table table : parsed.findAll(Table.class)) {
            if (table.node("this") instanceof Anonymous call && AssemblyFunctionCall.isFunction(call.string("this"))
                    && !call.list("expressions").isEmpty()) {
                calls.add(call);
            }
        }
        return calls;
    }

    /** 술어나 분석 함수 호출이 든 갈래의 순번. 어느 갈래에도 안 들면 0. 집합 연산이 아니면 호출하지 않는다. */
    private static int branchIndexOf(Expression node, List<Expression> branches) {
        for (Expression at = node; at != null; at = at.parent()) {
            for (int index = 0; index < branches.size(); index++) {
                if (branches.get(index) == at) {
                    return index;
                }
            }
        }
        return 0;
    }

    /** 이미 실린 리프는 건너뛰고 남은 것만 쪼갠다 — 같은 조건을 두 번 싣지 않는다. */
    private void walkRemaining(Expression node, String clause, List<Map<String, Object>> out) {
        if (node == null || accounted.contains(node) || insideRawFragment(node)) {
            return;
        }
        if (node instanceof Paren) {
            walkRemaining(node.node("this"), clause, out);
            return;
        }
        if (node instanceof And) {
            walkRemaining(node.node("this"), clause, out);
            walkRemaining(node.node("expression"), clause, out);
            return;
        }
        walkPredicate(node, clause, out);
    }

    /** 원문 조각 안에 든 술어인가 — 조각에 글자 그대로 보이므로 따로 실을 것이 없다. */
    private boolean insideRawFragment(Expression node) {
        for (Expression at = node.parent(); at != null; at = at.parent()) {
            if (rawFragments.contains(at)) {
                return true;
            }
        }
        return false;
    }

    /**
     * 자리를 얻은 술어 수. 스윕이 있으므로 <b>질의의 모든 술어 리프 수와 같아야 한다</b> —
     * 코퍼스 전수 property 가 이 항등식을 바깥에서 센 값과 맞춰 본다(작아지면 어딘가에서 조용히
     * 사라졌다는 뜻이다).
     */
    private int accountedPredicates(Expression parsed) {
        int count = 0;
        for (Select select : parsed.findAll(Select.class)) {
            for (String clause : PREDICATE_CLAUSES) {
                count += countAccounted(predicateOf(select, clause));
            }
        }
        return count;
    }

    private int countAccounted(Expression node) {
        if (node == null) {
            return 0;
        }
        if (node instanceof Paren) {
            return countAccounted(node.node("this"));
        }
        if (node instanceof And) {
            return countAccounted(node.node("this")) + countAccounted(node.node("expression"));
        }
        return accounted.contains(node) || insideRawFragment(node) ? 1 : 0;
    }

    /**
     * 표에 실린 항목 회계 — 분해가 얼마나 온전한지 실서비스에서 세기 위한 것이다.
     * {@code scoped} 가 0 인 질의가 곧 "조건이 전부 조건 목록에 실린" 질의다.
     *
     * <p>{@code rendered}/{@code raw} 는 모든 항목을 둘로 가르고, {@code scoped} 는 그중 조건
     * 목록 <b>밖</b>에 실린 수다(겹친다). 갈래 0 은 평평한 버킷과 같은 내용이라 두 번 세지 않는다 —
     * 다만 합친 결과의 정렬이 평평한 {@code order_by} 를 덮었으면 갈래 0 자기 정렬은 갈래에만 있으니 센다.
     */
    private Map<String, Object> coverageOf(Map<String, Object> result, Expression parsed) {
        int[] counts = new int[3];
        countItems(result, COUNTED_BUCKETS, counts);
        List<Map<String, Object>> branches = renderedBranches(result);
        if (!branches.isEmpty() && combinedOrderingReplacedFlat(result)) {
            countItems(branches.get(0), List.of("order_by"), counts);
        }
        for (int index = 1; index < branches.size(); index++) {
            if (branches.get(index).containsKey("raw_sql")) {
                counts[1]++;
            }
            countItems(branches.get(index), COUNTED_BUCKETS, counts);
        }
        for (Map<String, Object> combination : renderedList(result, "combinations")) {
            countItems(combination, List.of("order_by"), counts);
        }
        Map<String, Object> coverage = new LinkedHashMap<>();
        coverage.put("rendered", counts[0]);
        coverage.put("raw", counts[1]);
        coverage.put("scoped", counts[2]);
        coverage.put("predicates", accountedPredicates(parsed));
        return coverage;
    }

    private static boolean combinedOrderingReplacedFlat(Map<String, Object> result) {
        return result.get("set_operation") instanceof Map<?, ?> setOperation
                && setOperation.get("order_by") instanceof List<?> combined && !combined.isEmpty();
    }

    private static void countItems(Map<String, Object> buckets, List<String> names, int[] counts) {
        for (String name : names) {
            if (!(buckets.get(name) instanceof List<?> items)) {
                continue;
            }
            for (Object item : items) {
                if (!(item instanceof Map<?, ?> entry)) {
                    continue;
                }
                counts[entry.containsKey("raw_sql") ? 1 : 0]++;
                if ("scoped_filters".equals(name)) {
                    counts[2]++;
                }
            }
        }
    }

    private static List<Map<String, Object>> renderedBranches(Map<String, Object> result) {
        return renderedList(result, "branches");
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> renderedList(Map<String, Object> result, String key) {
        if (result.get("set_operation") instanceof Map<?, ?> setOperation
                && setOperation.get(key) instanceof List<?> items) {
            return (List<Map<String, Object>>) items;
        }
        return List.of();
    }

    /** 스윕이 주운 것을 조건 밖 자리에 잇는다 — 그 자리가 아직 없으면 만든다. */
    @SuppressWarnings("unchecked")
    private static void appendScoped(Map<String, Object> result, List<Map<String, Object>> entries) {
        if (entries.isEmpty()) {
            return;
        }
        if (result.get("scoped_filters") instanceof List<?> existing) {
            ((List<Map<String, Object>>) existing).addAll(entries);
            return;
        }
        result.put("scoped_filters", entries);
    }

    /** FROM 과 모든 JOIN 대상 — 필수 여부를 가리지 않는다. 가르는 것은 {@link #requiredSources}. */
    private static List<Expression> allSources(Select select) {
        List<Expression> sources = new ArrayList<>();
        From from = select.from();
        if (from != null && from.node("this") != null) {
            sources.add(from.node("this"));
        }
        for (Expression node : select.joins()) {
            Expression target = ((Join) node).target();
            if (target != null) {
                sources.add(target);
            }
        }
        return sources;
    }

    /** 같은 자리인지는 동일성으로 본다 — 같은 모양의 다른 소스가 둘 있을 수 있다. */
    private static boolean contains(List<Expression> sources, Expression node) {
        for (Expression source : sources) {
            if (source == node) {
                return true;
            }
        }
        return false;
    }

    /**
     * 모든 출력 행이 그 소스의 행을 동반하는 자리만 따라간다 — 그 소스의 WHERE 라야 출력 전체에
     * 참이라 끌어올려도 의미가 보존된다. LEFT 의 우변, FULL 의 양쪽은 뺀다.
     *
     * <p>함정: 필수 여부는 join 순서로 정해진다. RIGHT·FULL 은 그때까지 쌓인 좌변 전체를 nullable 로
     * 만든다 — 앞에서 INNER 로 붙은 소스도 마찬가지다. 반대로 RIGHT 의 우변은 보존 쪽이라 필수다.
     */
    private static List<Expression> requiredSources(Select select) {
        List<Expression> sources = new ArrayList<>();
        From from = select.from();
        if (from != null && from.node("this") != null) {
            sources.add(from.node("this"));
        }
        for (Expression node : select.joins()) {
            Join join = (Join) node;
            String side = join.string("side");
            String kind = join.string("kind");
            boolean sideless = side == null || side.isBlank();
            if (!sideless && (side.equalsIgnoreCase("RIGHT") || side.equalsIgnoreCase("FULL"))) {
                sources.clear();
            }
            boolean required = sideless
                    ? kind == null || kind.isBlank()
                        || kind.equalsIgnoreCase("INNER") || kind.equalsIgnoreCase("CROSS")
                        || kind.equalsIgnoreCase("NATURAL")
                    : side.equalsIgnoreCase("RIGHT");
            if (required && join.target() != null) {
                sources.add(join.target());
            }
        }
        return sources;
    }

    private Select resolveSource(Expression source) {
        Expression node = source;
        while (node instanceof Paren) {
            node = node.node("this");
        }
        if (node instanceof Subquery subquery) {
            return subquery.node("this") instanceof Select select ? select : null;
        }
        if (node instanceof Table table && table.identifier() != null
                && table.node("db") == null && table.node("catalog") == null) {
            // 이름만 맞추면 안 된다 — 서브쿼리 안에서 선언한 CTE 는 밖에서 보이지 않아, 거기서 같은 이름은 실테이블이다.
            CTE cte = AstNodes.visibleCte(table, dialect);
            return cte != null && cte.node("this") instanceof Select body ? body : null;
        }
        return null;
    }

    /**
     * 이 층의 WHERE 를 끌어올려도 뜻이 보존되는가.
     *
     * <p>집계 층은 통과시킨다 — 집계 <b>이전</b> 필터라 출력의 모든 그룹이 그 조건을 만족하는
     * 행만으로 구성된다. 반면 DISTINCT·LIMIT(FETCH·TOP 포함)·OFFSET·QUALIFY 같은 표본·윈도 층은 막는다:
     * 표본 일부에만 참인 조건을 완결된 조건처럼 적으면 그건 오해를 만든다.
     */
    private static boolean canLiftThrough(Select select) {
        for (String key : List.of("distinct", "qualify", "limit", "offset", "fetch", "top")) {
            if (select.arg(key) != null) {
                return false;
            }
        }
        return true;
    }

    // -- deep — 판정 신호 ------------------------------------------------

    /**
     * 모든 SELECT 를 열거해 집계 시그니처·식-내부 어휘·안쪽 조건·안쪽 분류 기준을 모은다.
     *
     * <p>5 버킷은 최외곽만 보므로, 서브쿼리 래핑 스타일에서는 집계가 안쪽에 숨어 잡히지 않는다.
     * 게이트에는 과수집이 안전한 방향이라(증거가 늘 뿐) 여기서는 넓게 모은다.
     */
    private Map<String, Object> deepTrace(Expression parsed) {
        List<Select> scopes = new ArrayList<>(parsed.findAll(Select.class));
        // 같은 별칭이 여러 스코프에 정의되면 최외곽(깊이가 작은 쪽) 정의가 이긴다.
        scopes.sort((left, right) -> Integer.compare(selectDepth(left), selectDepth(right)));

        Map<String, List<ExpressionVocabulary>> aliasDefinitions = new LinkedHashMap<>();
        for (Select select : scopes) {
            for (Expression projection : select.projections()) {
                if (projection instanceof Alias alias) {
                    String name = SelectAliasTrace.aliasNameOf(alias);
                    if (name != null && !name.isBlank()) {
                        aliasDefinitions.computeIfAbsent(name.toLowerCase(Locale.ROOT),
                                key -> new ArrayList<>()).add(vocabulary(alias.node("this")));
                    }
                }
            }
        }

        List<Map<String, Object>> metrics = new ArrayList<>();
        Set<String> seenMetrics = new LinkedHashSet<>();
        List<Map<String, Object>> filters = new ArrayList<>();
        Set<String> seenFilters = new LinkedHashSet<>();
        List<Map<String, Object>> groupBy = new ArrayList<>();
        Set<String> seenGroups = new LinkedHashSet<>();

        for (Select select : scopes) {
            int depth = selectDepth(select);
            for (Map<String, Object> metric : metrics(select, true)) {
                if (!Boolean.TRUE.equals(metric.get("aggregated"))) {
                    continue;
                }
                String name = String.valueOf(metric.get("name")).toLowerCase(Locale.ROOT);
                if (name.isBlank() || !seenMetrics.add(name)) {
                    continue;
                }
                ExpressionVocabulary chained = chain(name, aliasDefinitions);
                Map<String, Object> entry = new LinkedHashMap<>(metric);
                entry.put("depth", depth);
                entry.put("expr_cols", chained.columns());
                entry.put("expr_lits", chained.literals());
                metrics.add(entry);
            }

            List<Map<String, Object>> scopeFilters = new ArrayList<>();
            for (String clause : PREDICATE_CLAUSES) {
                walkPredicate(predicateOf(select, clause), clause, scopeFilters, false);
            }
            for (Map<String, Object> filter : scopeFilters) {
                // 한정자까지 키에 넣는다 — `d1.d_year BETWEEN …` 과 `d3.d_year BETWEEN …` 는
                // 글자만 같고 서로 다른 조건이다.
                String key = filter.get("column") + "\t" + filter.get("table") + "\t"
                        + filter.get("op") + "\t" + filter.get("literals") + "\t"
                        + filter.get("clause") + "\t" + filter.get("raw_sql");
                if (seenFilters.add(key)) {
                    filters.add(filter);
                }
            }

            for (Map<String, Object> group : groupBy(select, false)) {
                Object column = group.get("column");
                if (column == null) {
                    continue;
                }
                String key = String.valueOf(column).toLowerCase(Locale.ROOT);
                if (!key.isBlank() && seenGroups.add(key)) {
                    groupBy.add(group);
                }
            }
        }

        if (metrics.isEmpty() && filters.isEmpty() && groupBy.isEmpty()) {
            return null;
        }
        Map<String, Object> deep = new LinkedHashMap<>();
        deep.put("metrics", metrics);
        deep.put("filters", filters);
        deep.put("group_by", groupBy);
        return deep;
    }

    private record ExpressionVocabulary(List<String> columns, List<String> literals) {
    }

    /** 식 안에서 짚은 컬럼과 문자열 리터럴 — "그 컬럼 자신의 식" 에서 온 어휘 재료다. */
    private static ExpressionVocabulary vocabulary(Expression node) {
        Set<String> columns = new TreeSet<>();
        Set<String> literals = new TreeSet<>();
        if (node != null) {
            for (Column column : node.findAll(Column.class)) {
                if (column.name() != null && !column.name().isBlank()) {
                    columns.add(column.name().toLowerCase(Locale.ROOT));
                }
            }
            for (Literal literal : node.findAll(Literal.class)) {
                if (literal.isString() && literal.value() != null && !literal.value().isEmpty()) {
                    literals.add(literal.value());
                }
            }
        }
        return new ExpressionVocabulary(new ArrayList<>(columns), new ArrayList<>(literals));
    }

    /**
     * 별칭 사슬을 따라간다 — {@code CASE WHEN dv='입금' THEN amt END AS x} 다음에
     * {@code SUM(x) AS y} 처럼 집계 인자가 중간 별칭이면, 그 정의까지 내려가 어휘를 합친다.
     */
    private static ExpressionVocabulary chain(String alias,
                                              Map<String, List<ExpressionVocabulary>> definitions) {
        Set<String> columns = new TreeSet<>();
        Set<String> literals = new TreeSet<>();
        Set<String> visited = new LinkedHashSet<>();
        List<String> stack = new ArrayList<>(List.of(alias.toLowerCase(Locale.ROOT)));
        while (!stack.isEmpty()) {
            String current = stack.remove(stack.size() - 1);
            if (!visited.add(current)) {
                continue;
            }
            for (ExpressionVocabulary definition : definitions.getOrDefault(current, List.of())) {
                literals.addAll(definition.literals());
                for (String column : definition.columns()) {
                    columns.add(column);
                    stack.add(column);
                }
            }
        }
        return new ExpressionVocabulary(new ArrayList<>(columns), new ArrayList<>(literals));
    }

    private static int selectDepth(Expression node) {
        int depth = 0;
        for (Expression at = node.parent(); at != null; at = at.parent()) {
            if (at instanceof Select) {
                depth++;
            }
        }
        return depth;
    }
}
