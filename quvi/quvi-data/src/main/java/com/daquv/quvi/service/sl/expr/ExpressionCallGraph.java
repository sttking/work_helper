package com.daquv.quvi.service.sl.expr;

import com.daquv.quvi.entity.SemanticExpression;
import com.daquv.quvi.service.sql.analyze.ExpressionCalls;
import com.daquv.quvi.service.sql.analyze.ExpressionCalls.Call;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * expression 사이의 {@code EXPRESSION('name')} 호출 — 누가 누구를 부르는가.
 *
 * <p>호출은 의존이다: 불리는 쪽이 사라지거나 바뀌면 부르는 쪽 SQL 이 더는 돌지 않는다. 그래서 cascade 는 이 그래프를
 * 거슬러 올라가며 따라간다 — 지워지는 expression 을 부르는 것도, 그것을 부르는 것도.
 *
 * <p>계약: 불리는 이름은 대소문자를 접어 비교한다 — 펼치는 쪽({@code ExpressionExpansion})과 같은 규칙이다. 이름은
 * 대소문자까지 달라야 다른 것이라, 접은 이름 하나에 expression 이 여럿일 수 있다({@link #namesakes}). 부르는 쪽은
 * 이름 그대로 따로 센다.
 */
public final class ExpressionCallGraph {

    private final List<SemanticExpression> expressions;
    private final Map<String, Set<String>> callsByName;
    private final Map<String, List<SemanticExpression>> byKey;

    private ExpressionCallGraph(List<SemanticExpression> expressions, Map<String, Set<String>> callsByName,
                                Map<String, List<SemanticExpression>> byKey) {
        this.expressions = expressions;
        this.callsByName = callsByName;
        this.byKey = byKey;
    }

    /** 본문에 호출이 있을 수 있는가 — 없으면 방언을 몰라도 그래프가 비어 있다. */
    public static boolean mayCall(String expr) {
        return expr != null && expr.toUpperCase(Locale.ROOT).contains(ExpressionCalls.FUNCTION);
    }

    /** @param dialect 본문을 읽을 방언. 어느 본문도 {@link #mayCall} 이 아니면 null 이어도 된다 */
    public static ExpressionCallGraph of(List<SemanticExpression> expressions, Dialect dialect) {
        return of(expressions, body -> dialect);
    }

    /**
     * @param dialectOf 본문을 읽을 방언 — 소스가 여럿인 Universe 에서는 본문마다 다르다. {@link #mayCall} 인 본문에만
     *                  묻는다
     */
    public static ExpressionCallGraph of(List<SemanticExpression> expressions, Function<String, Dialect> dialectOf) {
        Map<String, Set<String>> callsByName = new LinkedHashMap<>();
        Map<String, List<SemanticExpression>> byKey = new LinkedHashMap<>();
        for (SemanticExpression e : expressions) {
            callsByName.put(e.getName(),
                    calledNames(e.getExpr(), mayCall(e.getExpr()) ? dialectOf.apply(e.getExpr()) : null));
            byKey.computeIfAbsent(key(e.getName()), k -> new ArrayList<>()).add(e);
        }
        return new ExpressionCallGraph(List.copyOf(expressions), callsByName, byKey);
    }

    /** 이 본문이 부르는 이름(소문자). 본문이 어떤 관형이든 읽는다 — 읽지 못하면 빈 집합이다. */
    public static Set<String> calledNames(String expr, Dialect dialect) {
        Set<String> out = new LinkedHashSet<>();
        Parsed parsed = parse(expr, dialect);
        if (parsed == null) return out;
        for (Call call : ExpressionCalls.find(parsed.tree())) {
            if (call.name() != null) out.add(key(call.name()));
        }
        return out;
    }

    /**
     * 본문 안의 {@code EXPRESSION('from')} 을 {@code EXPRESSION('to')} 로. 바뀐 것이 없으면 원문 그대로다 — 주석과
     * 나머지 글자는 건드리지 않는다.
     *
     * @param exactCase true 면 {@code from} 과 대소문자까지 같게 쓴 호출만 고친다
     */
    public static String renameCalls(String expr, String from, String to, Dialect dialect, boolean exactCase) {
        Parsed parsed = parse(expr, dialect);
        if (parsed == null) return expr;
        SqlRewrite rewrite = SqlRewrite.of(parsed.wrapped().sql());
        for (Call call : ExpressionCalls.find(parsed.tree())) {
            if (call.name() == null || !(exactCase ? call.name().equals(from) : key(call.name()).equals(key(from)))) {
                continue;
            }
            Expression literal = call.node().list("expressions").get(0);
            if (literal.hasSpan() && literal.start() >= parsed.wrapped().bodyStart()
                    && literal.end() <= parsed.wrapped().bodyEnd()) {
                rewrite.replace(literal, dialect.stringLiteral(to));
            }
        }
        if (rewrite.isEmpty()) return expr;
        String applied = rewrite.apply();
        int delta = applied.length() - parsed.wrapped().sql().length();
        return applied.substring(parsed.wrapped().bodyStart(), parsed.wrapped().bodyEnd() + delta);
    }

    /**
     * 이름이 {@code from} 에서 {@code to} 로 바뀌면 고쳐 쓰이는 본문 — 바뀌는 것만, 이 그래프의 순서로. 저장 관문과
     * cascade 가 같은 규칙으로 고쳐야 관문이 판정한 모습이 그대로 저장된다.
     *
     * <p>계약: 이 그래프는 이름이 이미 {@code to} 로 바뀐 모습이어야 한다.
     */
    public List<RenamedCall> callersAfterRename(String from, String to, Dialect dialect) {
        return callersAfterRename(from, to, body -> dialect);
    }

    /** @param dialectOf 부르는 쪽 본문을 읽을 방언 */
    public List<RenamedCall> callersAfterRename(String from, String to, Function<String, Dialect> dialectOf) {
        // 옛 이름과 대소문자만 다른 expression 이 남으면 접은 이름이 그것을 가리킨다 — 옛 이름 그대로 쓴 호출만 따라온다.
        boolean namesakeStays = namesakes(from).stream().anyMatch(e -> !e.getName().equals(to));
        List<RenamedCall> out = new ArrayList<>();
        for (SemanticExpression caller : directCallers(from)) {
            String rewritten =
                    renameCalls(caller.getExpr(), from, to, dialectOf.apply(caller.getExpr()), namesakeStays);
            if (!rewritten.equals(caller.getExpr())) out.add(new RenamedCall(caller, rewritten));
        }
        return out;
    }

    public record RenamedCall(SemanticExpression caller, String expr) {
    }

    /** 이 이름의 expression 이 부르는 것(소문자). */
    public Set<String> callees(String name) {
        return callsByName.getOrDefault(name, Set.of());
    }

    /** 이 이름으로 부르면 맞는 expression 전부 — 둘 이상이면 그 호출은 어느 쪽인지 정할 수 없다. */
    public List<SemanticExpression> namesakes(String name) {
        return byKey.getOrDefault(key(name), List.of());
    }

    /** 이 이름을 바로 부르는 expression. */
    public List<SemanticExpression> directCallers(String name) {
        List<SemanticExpression> out = new ArrayList<>();
        String wanted = key(name);
        for (SemanticExpression e : expressions) {
            if (callees(e.getName()).contains(wanted)) out.add(e);
        }
        return out;
    }

    /**
     * {@code roots} 를 부르는 expression 과 그것을 부르는 것까지 — roots 자신은 빼고, 부르는 순서(가까운 것부터)로.
     */
    public List<SemanticExpression> transitiveCallers(Set<String> roots) {
        Set<String> seen = new LinkedHashSet<>(roots);
        Deque<String> queue = new ArrayDeque<>(seen);
        List<SemanticExpression> out = new ArrayList<>();
        while (!queue.isEmpty()) {
            String at = queue.poll();
            for (SemanticExpression caller : directCallers(at)) {
                if (seen.add(caller.getName())) {
                    out.add(caller);
                    queue.add(caller.getName());
                }
            }
        }
        return out;
    }

    /** {@code direct} 에 그것들을 (거슬러) 부르는 expression 을 더한 목록. 순서: direct 먼저. */
    public List<SemanticExpression> withCallers(List<SemanticExpression> direct) {
        if (direct.isEmpty()) return direct;
        Set<String> roots = new LinkedHashSet<>();
        for (SemanticExpression e : direct) roots.add(e.getName());
        List<SemanticExpression> out = new ArrayList<>(direct);
        out.addAll(transitiveCallers(roots));
        return out;
    }

    /**
     * 이름에서 시작하는 가장 긴 호출 사슬. 사슬이 자기에게 돌아오면 그 고리를 준다(첫 항목 = 마지막 항목).
     * 고리가 없으면 가장 긴 사슬이다 — 자기 자신이 첫 항목이다.
     */
    public List<String> longestChainOrCycle(String name) {
        Walk walk = new Walk();
        String root = key(name);
        List<String> cycle = walk.visit(root);
        if (cycle != null) return cycle;
        List<String> chain = new ArrayList<>();
        for (String at = root; at != null; at = walk.next.get(at)) chain.add(nameOf(at));
        return chain;
    }

    // 모든 단순 경로를 훑으면 같은 하위 expression 을 여럿이 부를 때 층마다 갈래가 곱해진다. 다 훑은 노드는 그 아래에
    // 고리가 없으니(있었다면 이미 돌려줬다) 그 아래 가장 긴 사슬만 기억해 두고 다시 내려가지 않는다.
    private final class Walk {
        private final List<String> path = new ArrayList<>();
        private final Set<String> onPath = new HashSet<>();
        private final Map<String, Integer> length = new HashMap<>();
        private final Map<String, String> next = new HashMap<>();

        private List<String> visit(String at) {
            if (onPath.contains(at)) {
                List<String> cycle = new ArrayList<>();
                for (String p : path.subList(path.indexOf(at), path.size())) cycle.add(nameOf(p));
                cycle.add(nameOf(at));
                return cycle;
            }
            if (length.containsKey(at)) return null;
            path.add(at);
            onPath.add(at);
            int longest = 0;
            String longestNext = null;
            for (String callee : calls(at)) {
                if (!byKey.containsKey(callee)) continue;
                List<String> cycle = visit(callee);
                if (cycle != null) return cycle;
                // 같은 길이면 먼저 부른 쪽 — 사슬이 본문의 호출 순서를 따른다.
                if (length.get(callee) > longest) {
                    longest = length.get(callee);
                    longestNext = callee;
                }
            }
            path.remove(path.size() - 1);
            onPath.remove(at);
            length.put(at, longest + 1);
            next.put(at, longestNext);
            return null;
        }
    }

    // 고리와 깊이는 접은 이름 사이에서 잰다 — 접은 이름이 같은 것들의 호출을 합쳐, 어느 쪽으로 펴든 넘는 것을 잡는다.
    private Set<String> calls(String key) {
        Set<String> out = new LinkedHashSet<>();
        for (SemanticExpression e : byKey.getOrDefault(key, List.of())) out.addAll(callees(e.getName()));
        return out;
    }

    private String nameOf(String key) {
        List<SemanticExpression> named = byKey.get(key);
        return named != null ? named.get(0).getName() : key;
    }

    static String key(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }

    private record Parsed(SlExprWrapper.Wrapped wrapped, Expression tree) {
    }

    private static Parsed parse(String expr, Dialect dialect) {
        if (!mayCall(expr) || dialect == null) {
            return null;
        }
        SlExprWrapper.Wrapped wrapped = SlExprWrapper.wrapExpressionWithSpan(expr);
        try {
            return new Parsed(wrapped, SqlAst.parseOne(wrapped.sql(), dialect));
        } catch (RuntimeException e) {
            return null;
        }
    }
}
