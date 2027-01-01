package com.daquv.quvi.service.sql.guardrule;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.daquv.quvi.service.sql.guardrule.GuardRuleCondition.Clause;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.FunctionCatalog;
import com.daquv.quvi.sqlast.exp.Anonymous;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.CurrentTimestamp;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.Hint;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.If;
import com.daquv.quvi.sqlast.exp.Literal;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.SetOperation;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Var;

/**
 * 물리 SQL 의 구문 트리를 Guard Rule 로 판정하는 단 하나의 자리. 문장 텍스트를 읽지 않는다 — 읽는 일은 방언을 아는 파서가 한다.
 *
 * <p>트리는 이름 치환 <b>뒤</b>의 것이어야 한다. 읽지 못한 문장에 무엇을 할지는 부르는 쪽의 몫이다.
 */
public final class GuardRules {

    private static final Pattern INTEGER = Pattern.compile("\\d+");

    // 파서가 이름 대신 제 node 로 읽는 호출과 그 철자. 파서가 철자를 더 받으면 여기도 더한다 — 빠진 철자로 쓴 규칙은
    // 저장은 되고 아무것도 막지 않는다.
    private static final Map<String, List<String>> PARSED_SPELLINGS = Map.of(
            "Substring", List.of("SUBSTRING", "SUBSTR"),
            "TryCast", List.of("TRY_CAST", "SAFE_CAST"),
            "Cast", List.of("CAST"),
            "Extract", List.of("EXTRACT"),
            "CurrentDate", List.of("CURRENT_DATE"),
            "CurrentTimestamp", List.of("CURRENT_TIMESTAMP"),
            "CurrentTime", List.of("CURRENT_TIME"),
            "CurrentUser", List.of("CURRENT_USER"));

    private GuardRules() {
    }

    /** 규칙 하나가 어긴 것 — {@link #message()} 가 그대로 에이전트·사용자에게 나간다. */
    public record Violation(GuardRule rule, String found) {

        public String message() {
            StringBuilder out = new StringBuilder("This DB Source refuses this SQL (Guard Rule `")
                    .append(rule.name()).append("`): ").append(found).append('.');
            out.append(' ').append(rule.guidance() != null ? rule.guidance() : defaultGuidance(rule.condition()));
            return out.toString();
        }

        private static String defaultGuidance(GuardRuleCondition c) {
            return switch (c.assertion()) {
                case FORBID -> c.without() != null
                        ? "Add a " + c.without().word().toUpperCase(Locale.ROOT) + " clause there, or rewrite the SQL without it."
                        : "Rewrite the SQL without it.";
                case REQUIRE -> "Rewrite the SQL so that it has one.";
                case COUNT -> "Rewrite the SQL with " + c.comparison().phrase(c.limit()) + " of them.";
                case ARG -> "Rewrite the SQL with a value of " + c.comparison().phrase(c.limit()) + ".";
                case DEPTH -> "Rewrite the SQL with nesting of " + c.comparison().phrase(c.limit()) + " levels.";
            };
        }
    }

    /** 어긴 규칙을 규칙 순서대로. 다 지켰으면 빈 목록. */
    public static List<Violation> check(Expression parsed, List<GuardRule> rules) {
        List<Violation> violations = new ArrayList<>();
        if (parsed == null || rules == null) {
            return violations;
        }
        for (GuardRule rule : rules) {
            String found = violation(parsed, rule.condition());
            if (found != null) {
                violations.add(new Violation(rule, found));
            }
        }
        return violations;
    }

    private static String violation(Expression parsed, GuardRuleCondition c) {
        List<Node> nodes = select(parsed, c);
        return switch (c.assertion()) {
            case FORBID -> nodes.isEmpty() ? null : "found " + describe(c, nodes);
            case REQUIRE -> nodes.isEmpty() ? "no " + describe(c, List.of()) + " found, at least one is required" : null;
            case COUNT -> c.comparison().holds(nodes.size(), c.limit()) ? null
                    : "found " + nodes.size() + ", " + c.comparison().phrase(c.limit()) + " allowed"
                    + (nodes.isEmpty() ? "" : " (" + describe(c, nodes) + ")");
            case ARG -> argumentOutOfBounds(nodes, c);
            case DEPTH -> {
                int depth = depth(nodes);
                yield c.comparison().holds(depth, c.limit()) ? null
                        : describe(c, List.of()) + " nested " + depth + " deep, " + c.comparison().phrase(c.limit()) + " allowed";
            }
        };
    }

    private static String describe(GuardRuleCondition c, List<Node> nodes) {
        StringBuilder out = new StringBuilder(c.target().word());
        // 이름 없는 갈래(JOIN·SUBQUERY …)는 노드마다 같은 낱말이라 되풀이하지 않는다.
        Collection<String> shown = nodes.isEmpty() || !c.target().namable() ? c.names()
                : nodes.stream().map(Node::text).distinct().limit(5).toList();
        if (!shown.isEmpty()) {
            out.append(' ').append(String.join(", ", shown));
        }
        if (c.without() != null) {
            out.append(" without ").append(c.without().word().toUpperCase(Locale.ROOT));
        }
        return out.toString();
    }

    private static String argumentOutOfBounds(List<Node> nodes, GuardRuleCondition c) {
        for (Node node : nodes) {
            for (String argument : node.arguments()) {
                if (INTEGER.matcher(argument).matches()
                        && !holds(c.comparison(), new BigInteger(argument), c.limit())) {
                    return "found " + node.text() + ": " + argument + ", " + c.comparison().phrase(c.limit()) + " allowed";
                }
            }
        }
        return null;
    }

    // 인자는 int 를 넘을 수 있다 — 넘는 값은 상한·하한 어느 쪽이든 limit 보다 크다.
    private static boolean holds(GuardRuleCondition.Comparison comparison, BigInteger value, int limit) {
        int sign = value.compareTo(BigInteger.valueOf(limit));
        long clamped = sign > 0 ? (long) limit + 1 : sign < 0 ? (long) limit - 1 : limit;
        return comparison.holds(clamped, limit);
    }

    /** 같은 조건에 드는 노드가 안으로 겹친 가장 깊은 수. 하나도 없으면 0. */
    private static int depth(List<Node> nodes) {
        Set<Expression> matched = Collections.newSetFromMap(new IdentityHashMap<>());
        nodes.forEach(n -> matched.add(n.at()));
        int deepest = 0;
        for (Node node : nodes) {
            int depth = 1;
            for (Expression up = node.at().parent(); up != null; up = up.parent()) {
                if (matched.contains(up)) {
                    depth++;
                }
            }
            deepest = Math.max(deepest, depth);
        }
        return deepest;
    }

    /** 조건의 대상 중 이름·without 에 드는 노드. */
    private static List<Node> select(Expression parsed, GuardRuleCondition c) {
        List<Node> all = new ArrayList<>();
        switch (c.target()) {
            case HINT -> {
                for (Hint hint : parsed.findAll(Hint.class)) {
                    for (Expression item : hint.list("expressions")) {
                        all.add(hintNode(item));
                    }
                }
            }
            case FUNCTION -> {
                for (Func call : parsed.findAll(Func.class)) {
                    // 힌트 안의 `PARALLEL(a 4)` 는 힌트 항목이지 함수 호출이 아니다. If 는 CASE 의 WHEN 갈래다.
                    if (call.findAncestor(Hint.class).isEmpty() && !(call instanceof If)) {
                        all.add(new Node(functionNames(call), literalArguments(call), call));
                    }
                }
            }
            default -> {
                for (Class<? extends Expression> type : c.target().types()) {
                    for (Expression e : parsed.findAll(type)) {
                        all.add(new Node(nameOf(e, c.target()), List.of(), e));
                    }
                }
            }
        }
        return all.stream()
                .filter(n -> n.names().stream().anyMatch(name -> c.matchesName(name, qualifiedName(n.at(), name))))
                .filter(n -> c.without() == null || lacks(n.at(), c.without()))
                .toList();
    }

    private static String nameOf(Expression e, GuardRuleTarget target) {
        if (e instanceof Table table) return table.name();
        if (e instanceof Column column) return column.name();
        return target.word().toUpperCase(Locale.ROOT);
    }

    // 쓴 그대로의 한정자만 붙인다 — 한정자 없이 쓴 테이블은 기본 스키마가 무엇이든 점 든 이름에 걸리지 않는다.
    private static String qualifiedName(Expression at, String name) {
        if (!(at instanceof Table table) || name == null) {
            return name;
        }
        StringBuilder out = new StringBuilder(name);
        for (String key : List.of("db", "catalog")) {
            if (!(table.node(key) instanceof Identifier part)) {
                break;
            }
            out.insert(0, part.name() + ".");
        }
        return out.toString();
    }

    // 노드 자신(JOIN 의 ON)에도, 그 노드가 든 query block(SELECT 의 WHERE)에도 그 절이 없어야 "없다"다.
    private static boolean lacks(Expression at, Clause clause) {
        if (has(at, clause)) {
            return false;
        }
        Expression block = at;
        while (block != null && !(block instanceof Select) && !(block instanceof SetOperation)) {
            block = block.parent();
        }
        return block == null || !has(block, clause);
    }

    private static boolean has(Expression e, Clause clause) {
        for (String key : clause.keys()) {
            Object value = e.arg(key);
            if (value instanceof Collection<?> list ? !list.isEmpty() : value != null) {
                return true;
            }
        }
        return false;
    }

    private static Node hintNode(Expression item) {
        if (item instanceof Anonymous call) {
            List<String> arguments = call.list("expressions").stream().map(a -> a.string("this")).toList();
            return new Node(call.string("this"), arguments, item);
        }
        return new Node(item instanceof Var ? item.string("this") : item.kind(), List.of(), item);
    }

    // 파서가 제 node 로 접은 호출은 원문 철자를 남기지 않으므로 접히는 철자 어느 것에도 걸린다 —
    // `forbid function CEILING` 은 `CEIL(x)` 도 막는다.
    private static List<String> functionNames(Func call) {
        if (call instanceof Anonymous anonymous) {
            return Collections.singletonList(anonymous.string("this"));
        }
        if (call instanceof CurrentTimestamp && call.flag("sysdate")) {
            return List.of("SYSDATE");
        }
        List<String> promoted = FunctionCatalog.spellingsOf(call);
        if (!promoted.isEmpty()) {
            return promoted;
        }
        return PARSED_SPELLINGS.getOrDefault(call.kind(), List.of(call.kind().toUpperCase(Locale.ROOT)));
    }

    private static List<String> literalArguments(Func call) {
        List<String> arguments = new ArrayList<>();
        for (Expression argument : call.arguments()) {
            if (argument instanceof Literal literal && !literal.isString()) {
                arguments.add(literal.value());
            }
        }
        return arguments;
    }

    /** 조건이 본 노드 하나 — 이름(걸리는 철자 전부, 첫 것이 보이는 이름)과, 힌트·함수의 인자 글자, 트리 안의 자리. */
    private record Node(List<String> names, List<String> arguments, Expression at) {

        Node(String name, List<String> arguments, Expression at) {
            this(Collections.singletonList(name), arguments, at);
        }

        String name() {
            return names.get(0);
        }

        String text() {
            return arguments.isEmpty() ? name() : name() + "(" + String.join(" ", arguments) + ")";
        }
    }
}
