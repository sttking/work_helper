package com.daquv.quvi.service.sql.analyze;

import com.daquv.quvi.service.sl.expr.ExprComments;
import com.daquv.quvi.service.sql.analyze.ExpressionCalls.Call;
import com.daquv.quvi.service.sql.analyze.ExpressionCalls.Classified;
import com.daquv.quvi.service.sql.analyze.ExpressionCalls.Shape;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.Scope;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.TableAlias;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;

/**
 * {@code EXPRESSION('name')} 호출을 그 본문으로 편다 — 안쪽 호출까지 펴고, 본문의 테이블 이름을 부르는 SQL 의 별칭으로
 * 바꿔 넣는다.
 *
 * <p>고르지 않는다: 이름이 없거나 둘 이상에 맞거나, 부를 수 없게 꺼져 있거나, 자리가 모양에 맞지 않거나, 본문의 테이블이 부르는 SQL
 * 에 없거나 둘 이상이면 문장 전체를 거부한다. 펴는 쪽이 짐작으로 고르면 에러 없이 다른 행을 읽는다.
 *
 * <p>값·조건은 괄호로 싸서 넣는다 — 본문의 OR 가 부르는 SQL 의 AND 와 묶이면 결과가 조용히 바뀐다. 목록은
 * {@code IN ( … )} 의 괄호 안에 그대로 들어간다.
 */
final class ExpressionExpansion {

    private ExpressionExpansion() {
    }

    /**
     * manifest 의 expression 한 건. {@code namesakes} 는 이름을 접으면 이 이름과 같아지는 expression 전부(자신 포함) —
     * 둘 이상이면 호출이 어느 쪽인지 정할 수 없다.
     */
    record Entry(String name, String body, boolean referenceable, List<String> namesakes) {

        Entry(String name, String body, boolean referenceable) {
            this(name, body, referenceable, List.of(name));
        }

        Entry withNamesake(String other) {
            List<String> all = new ArrayList<>(namesakes);
            all.add(other);
            return new Entry(name, body, referenceable, List.copyOf(all));
        }
    }

    record Outcome(String sql, List<SemanticRewrite.Applied> applied, ExpressionRejection rejection) {
    }

    private static final class Rejected extends RuntimeException {
        private final ExpressionRejection rejection;

        Rejected(String code, String message) {
            super(message, null, false, false);
            this.rejection = new ExpressionRejection(code, message);
        }
    }

    /**
     * @param entries      이름(소문자) → expression. 접은 이름이 같은 것이 여럿이면 {@link Entry#namesakes} 에 다 담는다
     * @param tableKey     부르는 SQL 의 FROM·JOIN 테이블 → 그 테이블의 semantic table 키(아니면 소문자 이름)
     * @param qualifierKey 본문 컬럼 → 그 한정자(쓰였으면 schema 까지)가 가리키는 테이블의 같은 규칙의 키
     * @param tableHasColumn 본문 서브쿼리의 테이블이 그 컬럼을 가졌는가 — {@link ExpressionCalls#bindingProblem} 의 것
     */
    static Outcome expand(String sql, Expression parsed, Dialect dialect, Map<String, Entry> entries,
                          Function<Table, String> tableKey, Function<Column, String> qualifierKey,
                          BiPredicate<Table, Identifier> tableHasColumn) {
        List<Call> calls = ExpressionCalls.find(parsed);
        if (calls.isEmpty()) {
            return new Outcome(sql, List.of(), null);
        }
        try {
            SqlRewrite rewrite = SqlRewrite.of(sql);
            List<SemanticRewrite.Applied> applied = new ArrayList<>();
            Map<String, Resolved> cache = new LinkedHashMap<>();
            for (Call call : calls) {
                if (!call.node().hasSpan()) continue;
                Resolved body = resolve(call, entries, dialect, new ArrayList<>(), cache, tableHasColumn);
                String problem = ExpressionCalls.placementProblem(call.node(), body.shape());
                if (problem != null) {
                    throw new Rejected(ExpressionRejection.MISPLACED,
                            "EXPRESSION('" + body.name() + "'): " + problem);
                }
                String bound = bind(body, call, dialect, tableKey, qualifierKey);
                String text = body.shape() == Shape.LIST ? bound : "(" + bound + ")";
                rewrite.replace(call.node(), text);
                applied.add(new SemanticRewrite.Applied("EXPRESSION",
                        "EXPRESSION('" + body.name() + "')", text, null));
            }
            return new Outcome(rewrite.isEmpty() ? sql : rewrite.apply(), applied, null);
        } catch (Rejected e) {
            return new Outcome(sql, List.of(), e.rejection);
        }
    }

    /** 안쪽 호출까지 편 본문 — 테이블 이름은 아직 본문 그대로다. {@code depth} 는 자기 자신을 포함한 겹 수. */
    private record Resolved(String name, String text, Shape shape, int depth) {
    }

    private static Resolved resolve(Call call, Map<String, Entry> entries, Dialect dialect,
                                    List<String> chain, Map<String, Resolved> cache,
                                    BiPredicate<Table, Identifier> tableHasColumn) {
        if (call.name() == null) {
            throw new Rejected(ExpressionRejection.BAD_CALL,
                    "EXPRESSION 은 따옴표로 감싼 expression 이름 하나만 받습니다: EXPRESSION('name').");
        }
        Entry entry = entries.get(call.name().toLowerCase(Locale.ROOT));
        if (entry == null) {
            throw new Rejected(ExpressionRejection.UNKNOWN,
                    "'" + call.name() + "' 라는 expression 이 없습니다 — GetTableSchema 의 expressions 에 있는 이름을 씁니다.");
        }
        // 이름은 대소문자까지 달라야 다른 것이라 접으면 둘 이상에 맞을 수 있다 — 하나를 고르면 다른 본문을 편다.
        if (entry.namesakes().size() > 1) {
            throw new Rejected(ExpressionRejection.NAME_AMBIGUOUS,
                    "EXPRESSION('" + call.name() + "') 는 대소문자만 다른 expression " + String.join(", ", entry.namesakes())
                            + " 에 모두 맞아 어느 것인지 정할 수 없습니다 — 쓰려던 expression 의 expr 을 직접 써 넣습니다.");
        }
        if (!entry.referenceable()) {
            throw new Rejected(ExpressionRejection.NOT_REFERENCEABLE,
                    "'" + entry.name() + "' 는 EXPRESSION() 으로 부를 수 없습니다 — 그 expr 을 직접 써 넣습니다.");
        }
        String key = entry.name().toLowerCase(Locale.ROOT);
        if (chain.contains(key)) {
            throw new Rejected(ExpressionRejection.CYCLE,
                    "expression 이 서로를 부릅니다: " + String.join(" → ", chain) + " → " + entry.name()
                            + " — 고리 안 한 expression 의 expr 을 직접 써 넣습니다.");
        }
        Resolved cached = cache.get(key);
        // 이미 편 본문은 안쪽 겹째로 돌아오므로, 이 자리까지의 사슬 길이에 그 겹 수를 더해 잰다.
        if (chain.size() + (cached == null ? 1 : cached.depth()) > ExpressionCalls.MAX_DEPTH) {
            throw new Rejected(ExpressionRejection.TOO_DEEP,
                    "EXPRESSION 은 " + ExpressionCalls.MAX_DEPTH + " 겹까지만 펼칩니다: " + String.join(" → ", chain) + " → " + entry.name()
                            + " — 사슬 안 한 expression 의 expr 을 직접 써 넣습니다.");
        }
        if (cached != null) return cached;

        String stripped = ExprComments.strip(entry.body());
        Classified classified = ExpressionCalls.classify(stripped, dialect);
        if (!classified.valid()) {
            throw new Rejected(ExpressionRejection.NOT_REFERENCEABLE,
                    "'" + entry.name() + "' 는 부를 수 있는 모양이 아닙니다: " + classified.problem());
        }
        // 저장 관문을 지나지 않고 들어온 본문(merge·JSON import)도 있다 — 테이블 이름 없는 컬럼은 bind 가 건너뛰어
        // 부르는 자리의 같은 이름 컬럼에 붙으니, 그대로 펴면 에러 없이 다른 행을 읽는다.
        String binding = ExpressionCalls.bindingProblem(stripped, dialect, tableHasColumn);
        if (binding != null) {
            throw new Rejected(ExpressionRejection.NOT_REFERENCEABLE,
                    "'" + entry.name() + "' 는 부를 수 있는 본문이 아닙니다: " + binding + " 그 expr 을 직접 써 넣습니다.");
        }
        Expression parsed = ExpressionCalls.parseBody(stripped, dialect);
        List<Call> inner = parsed == null ? List.of() : ExpressionCalls.find(parsed);
        String text = stripped;
        int depth = 1;
        if (!inner.isEmpty()) {
            List<String> next = new ArrayList<>(chain);
            next.add(key);
            SqlRewrite rewrite = SqlRewrite.of(ExpressionCalls.BODY_PREFIX + stripped);
            for (Call call2 : inner) {
                if (!call2.node().hasSpan()) continue;
                Resolved body = resolve(call2, entries, dialect, next, cache, tableHasColumn);
                String problem = ExpressionCalls.placementProblem(call2.node(), body.shape());
                if (problem != null) {
                    throw new Rejected(ExpressionRejection.MISPLACED,
                            "'" + entry.name() + "' 안의 EXPRESSION('" + body.name() + "'): " + problem);
                }
                rewrite.replace(call2.node(), body.shape() == Shape.LIST ? body.text() : "(" + body.text() + ")");
                depth = Math.max(depth, 1 + body.depth());
            }
            text = rewrite.apply().substring(ExpressionCalls.BODY_PREFIX.length());
        }
        Resolved resolved = new Resolved(entry.name(), text, classified.shape(), depth);
        cache.put(key, resolved);
        return resolved;
    }

    /** 본문의 테이블 한정자를 부르는 자리에서 보이는 그 테이블의 이름(별칭이 있으면 별칭)으로 바꾼다. */
    private static String bind(Resolved body, Call call, Dialect dialect,
                               Function<Table, String> tableKey, Function<Column, String> qualifierKey) {
        if (body.shape() == Shape.LIST) return body.text();
        Expression parsed = ExpressionCalls.parseBody(body.text(), dialect);
        if (parsed == null) return body.text();
        Map<Column, Scope> scopes = ExpressionCalls.columnScopes(parsed, dialect);
        SqlRewrite rewrite = SqlRewrite.of(ExpressionCalls.BODY_PREFIX + body.text());
        Map<String, String> bindings = new LinkedHashMap<>();
        for (Column column : parsed.findAll(Column.class)) {
            if (!(column.node("table") instanceof Identifier qualifier) || qualifier.name() == null
                    || !qualifier.hasSpan()) {
                continue;
            }
            String written = qualifier.name();
            String folded = written.toLowerCase(Locale.ROOT);
            if (ExpressionCalls.declaredInBody(scopes, column, folded)) continue;
            // schema 까지 쓴 한정자는 통째로 바꾼다 — 테이블 조각만 바꾸면 FIN.c.x 처럼 어디에도 없는 이름이 된다.
            List<Identifier> parts = qualifierParts(column);
            String path = String.join(".", parts.stream().map(part -> part.sql(dialect)).toList());
            String binding = bindings.computeIfAbsent(path,
                    k -> bindingFor(body.name(), column, call, dialect, tableKey, qualifierKey));
            if (!binding.equals(path)) {
                rewrite.replaceRange(parts.get(0).start(), qualifier.end(), binding);
            }
        }
        return rewrite.isEmpty() ? body.text() : rewrite.apply().substring(ExpressionCalls.BODY_PREFIX.length());
    }

    /** catalog · schema · 테이블, 쓰인 것만 왼쪽부터. */
    private static List<Identifier> qualifierParts(Expression reference) {
        List<Identifier> parts = new ArrayList<>();
        for (String key : List.of("catalog", "db", "table")) {
            if (reference.node(key) instanceof Identifier part) parts.add(part);
        }
        return parts;
    }

    private static String bindingFor(String expression, Column column, Call call, Dialect dialect,
                                     Function<Table, String> tableKey, Function<Column, String> qualifierKey) {
        String qualifier = column.qualifier();
        String wanted = qualifierKey.apply(column);
        for (Select scope = call.node().findAncestor(Select.class).orElse(null); scope != null;
             scope = scope.findAncestor(Select.class).orElse(null)) {
            Set<String> names = new LinkedHashSet<>();
            List<Table> sources = sources(scope);
            for (Table table : sources) {
                if (table.name() == null || !reads(table, column, wanted, tableKey)) continue;
                names.add(visibleName(table, sources, dialect));
            }
            if (names.size() == 1) {
                return names.iterator().next();
            }
            if (names.size() > 1) {
                throw new Rejected(ExpressionRejection.TABLE_AMBIGUOUS,
                        "EXPRESSION('" + expression + "') 는 " + qualifier + " 를 쓰는데 이 SQL 에 " + qualifier
                                + " 가 둘(" + String.join(", ", names) + ") 있습니다 — 어느 쪽인지 정할 수 없으니 그 expr 을 직접 써 넣습니다.");
            }
        }
        // 본문이 물리 이름으로 썼어도 agent 가 GetTableSchema 에서 본 semantic table 이름으로 알린다. expr 을 직접 써 넣어도
        // 같은 테이블이 없기는 마찬가지라 그 길은 권하지 않는다.
        throw new Rejected(ExpressionRejection.TABLE_MISSING,
                "EXPRESSION('" + expression + "') 는 " + wanted + " 를 쓰는데 이 SQL 의 FROM·JOIN 에 " + wanted
                        + " 가 없습니다 — GetTableSchema 의 Joins 로 " + wanted
                        + " 를 이어 붙이거나, 이 질문에 맞지 않는 expression 이면 쓰지 않습니다.");
    }

    /** 본문과 부르는 SQL 이 둘 다 schema 를 썼으면 그 schema 도 같아야 같은 테이블이다. */
    private static boolean reads(Table table, Column column, String wanted, Function<Table, String> tableKey) {
        for (String key : List.of("db", "catalog")) {
            if (table.node(key) instanceof Identifier there && column.node(key) instanceof Identifier here
                    && !there.name().equalsIgnoreCase(here.name())) {
                return false;
            }
        }
        boolean sameName = table.node("db") != null && column.node("db") != null
                && table.name().equalsIgnoreCase(column.qualifier());
        return sameName || wanted.equals(tableKey.apply(table));
    }

    /** 부르는 SQL 이 그 테이블을 부르는 이름, 쓰인 따옴표까지 — 벗기면 DB 가 대소문자를 접거나 공백에서 이름이 갈린다. */
    private static String visibleName(Table table, List<Table> sources, Dialect dialect) {
        if (table.node("alias") instanceof TableAlias alias && alias.node("this") instanceof Identifier name) {
            return name.sql(dialect);
        }
        if (table.identifier() == null) return table.name();
        String name = table.identifier().sql(dialect);
        // 별칭 없이 schema 만 다른 같은 이름이 함께 있으면 이름만으로는 어느 쪽인지 DB 가 정하지 못한다.
        boolean shared = sources.stream().anyMatch(other -> other != table
                && table.name().equalsIgnoreCase(other.aliasOrName()));
        return shared && table.node("db") instanceof Identifier schema ? schema.sql(dialect) + "." + name : name;
    }

    private static List<Table> sources(Select select) {
        List<Table> out = new ArrayList<>();
        if (select.from() != null && select.from().node("this") instanceof Table table) {
            out.add(table);
        }
        for (Expression join : select.joins()) {
            if (join.node("this") instanceof Table table) {
                out.add(table);
            }
        }
        return out;
    }
}
