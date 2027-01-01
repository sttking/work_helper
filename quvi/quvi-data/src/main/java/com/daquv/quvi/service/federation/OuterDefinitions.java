package com.daquv.quvi.service.federation;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.With;
import lombok.extern.slf4j.Slf4j;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 적합 호출의 입력 {@code (SELECT …)} 은 바깥 문장보다 먼저 혼자 돈다 — 그래서 그 자리에서 보이는 바깥 {@code WITH} 정의를 입력 앞에
 * 함께 싣는다. 어느 정의가 보이는지는 글자를 훑어 정하지 않고 파서의 이름 범위(CTE 의 선언 순서·중첩)를 따른다.
 *
 * <p>정의는 원문 글자 그대로 싣고, 범위마다 한 겹씩 중첩해 감싼다 — 같은 이름의 안팎 정의가 서로를 가리지 않는다.
 * 적합 호출을 품은 정의와 그것을 읽는 정의는 싣지 않는다: 아직 계산되지 않은 표다. 파서가 못 읽는 문장은 그대로 둔다(조립 판정도
 * 같은 파서라 그 문장은 어차피 거기서 막힌다).
 */
@Slf4j
final class OuterDefinitions {

    private static final Dialect DIALECT = Dialect.of("duckdb");
    private static final String HOLDER = "quvi_fit_input_";
    private static final Pattern MENTIONS_WITH = Pattern.compile("\\bwith\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern POSITION = Pattern.compile("\\(line (\\d+), col \\d+\\)");

    private OuterDefinitions() {
    }

    /** @return {@code calls} 와 같은 길이·순서. 입력에 실을 정의가 없으면 그 호출은 그대로다 */
    static List<AssemblyFunctionCall> carry(String sql, List<AssemblyFunctionCall> calls) {
        if (calls.stream().allMatch(c -> c.query() == null) || !MENTIONS_WITH.matcher(sql).find()) {
            return calls;
        }
        String text = withHolders(sql, calls);
        Expression root;
        try {
            root = SqlAst.parseOne(text, DIALECT);
        } catch (RuntimeException e) {
            // 파서 메시지는 멈춘 자리의 토큰(조건 값일 수 있다)을 되풀이한다 — 종류와 길이만 남긴다.
            log.info("[federation] 파서가 못 읽어 바깥 WITH 를 입력에 싣지 않는다: {} (sqlLength={})",
                    e.getClass().getSimpleName(), sql.length());
            return calls;
        }
        List<AssemblyFunctionCall> out = new ArrayList<>();
        for (int i = 0; i < calls.size(); i++) {
            AssemblyFunctionCall call = calls.get(i);
            Table holder = holderOf(root, HOLDER + i);
            out.add(call.query() == null || holder == null ? call : carried(call, text, holder));
        }
        return out;
    }

    /** 넘긴 이름이 호출 자리에서 보이는 바깥 {@code WITH} 정의로서 무엇을 읽는가. {@code source} 는 {@link Reach#SOURCE} 일 때만 있다. */
    record Definition(Reach reach, String source) {
        static final Definition NONE = new Definition(Reach.NONE, null);
    }

    enum Reach {
        /** 정의가 아니거나, 괄호로 옮겨도 다시 실패하는 정의(적합 호출을 품거나 읽는 것, 재귀) */
        NONE,
        /** 보관 결과만 읽는다 — 괄호 입력으로 바로 읽힌다 */
        STORED,
        /** 보관되지 않은 표를 (거쳐) 읽는다 — 그 행은 load 로 먼저 보관해야 한다 */
        SOURCE
    }

    /**
     * 표 이름으로 넘긴 {@code index} 번째 호출에서 {@code name} 이 어떤 바깥 {@code WITH} 정의인가 — 쓸 수 있는지는 {@link #carry} 가
     * 싣는 것과 같은 판단이다. {@code stored} 는 보관 이름(소문자). 파서가 못 읽으면 {@link Definition#NONE}.
     */
    static Definition definition(String sql, List<AssemblyFunctionCall> calls, int index, String name, Set<String> stored) {
        if (name == null || !MENTIONS_WITH.matcher(sql).find()) {
            return Definition.NONE;
        }
        String text = withHolders(sql, calls);
        Table holder;
        try {
            holder = holderOf(SqlAst.parseOne(text, DIALECT), HOLDER + index);
        } catch (RuntimeException e) {
            return Definition.NONE;
        }
        if (holder == null) {
            return Definition.NONE;
        }
        Set<String> unusable = new HashSet<>();
        Map<String, String> sourceOf = new HashMap<>();
        Set<String> overStored = new HashSet<>();
        Definition found = Definition.NONE;
        for (Level level : visibleLevels(holder)) {
            int at = 0;
            for (Expression cte : level.definitions()) {
                String defined = nameOf(cte);
                boolean bad = cannotMove(level, at++, cte) || readsHolderOrUnusable(cte, text, unusable);
                String source = bad ? null : sourceRead(cte, stored, overStored, sourceOf);
                unusable.remove(defined);
                overStored.remove(defined);
                sourceOf.remove(defined);
                if (bad) {
                    unusable.add(defined);
                } else if (source != null) {
                    sourceOf.put(defined, source);
                } else {
                    overStored.add(defined);
                }
                if (defined.equals(lower(name))) {
                    found = bad ? Definition.NONE
                            : source == null ? new Definition(Reach.STORED, null) : new Definition(Reach.SOURCE, source);
                }
            }
        }
        return found;
    }

    // 보관 이름도, 앞서 보관 결과만 읽는다고 본 정의도, 정의 안쪽 WITH 가 만든 이름도 아닌 표는 소스 DB 에만 있다 — 괄호 입력은
    // substrate 에서 도니 거기서 다시 '없는 표' 가 된다. 앞선 정의가 그런 표를 읽었으면 그 표를 그대로 짚는다.
    private static String sourceRead(Expression cte, Set<String> stored, Set<String> overStored,
                                     Map<String, String> sourceOf) {
        Set<String> inner = new HashSet<>();
        for (With with : cte.findAll(With.class)) {
            for (Expression definition : with.list("expressions")) {
                inner.add(nameOf(definition));
            }
        }
        for (Table table : cte.findAll(Table.class)) {
            if (table.identifier() == null) {
                continue;
            }
            String read = lower(table.name());
            if (stored.contains(read)) {
                continue;
            }
            if (table.node("db") == null) {
                if (inner.contains(read) || overStored.contains(read)) {
                    continue;
                }
                if (sourceOf.containsKey(read)) {
                    return sourceOf.get(read);
                }
            }
            return table.name();
        }
        return null;
    }

    /** {@link #carry} 가 이 문장을 읽지 못해 바깥 {@code WITH} 를 입력에 싣지 않았다면 {@link #stoppedIn} 의 값, 아니면 null. */
    static String unreadable(String sql, List<AssemblyFunctionCall> calls) {
        if (calls.stream().allMatch(c -> c.query() == null) || !MENTIONS_WITH.matcher(sql).find()) {
            return null;
        }
        return stoppedIn(withHolders(sql, calls));
    }

    /** 파서가 {@code text} 를 읽으면 null, 못 읽으면 멈춘 줄의 글. 줄을 모르면 빈 문자열이다. */
    static String stoppedIn(String text) {
        try {
            SqlAst.parseOne(text, DIALECT);
            return null;
        } catch (RuntimeException e) {
            // 줄 번호는 부르는 쪽 원문과 어긋날 수 있다(자리채움이 여러 줄 호출을 한 줄로 줄인다) — 번호 대신 그 줄의 글을 보인다.
            Matcher at = POSITION.matcher(String.valueOf(e.getMessage()));
            String[] lines = text.split("\\n", -1);
            int line = at.find() ? Integer.parseInt(at.group(1)) : 0;
            if (line < 1 || line > lines.length) {
                return "";
            }
            String stopped = lines[line - 1].strip();
            return stopped.length() > 120 ? stopped.substring(0, 120) + "…" : stopped;
        }
    }

    private static String withHolders(String sql, List<AssemblyFunctionCall> calls) {
        StringBuilder holders = new StringBuilder();
        int cursor = 0;
        for (int i = 0; i < calls.size(); i++) {
            holders.append(sql, cursor, calls.get(i).start()).append(HOLDER).append(i);
            cursor = calls.get(i).end();
        }
        return holders.append(sql.substring(cursor)).toString();
    }

    private static Table holderOf(Expression root, String name) {
        for (Table table : root.findAll(Table.class)) {
            if (name.equals(table.name())) {
                return table;
            }
        }
        return null;
    }

    /** 한 {@code WITH} 가 호출 자리에 보여 주는 정의 — 호출이 그 {@code WITH} 의 어느 정의 안에 있으면 그 앞의 것만이다. */
    private record Level(List<Expression> definitions, boolean recursive, List<String> allNames) {
    }

    private static AssemblyFunctionCall carried(AssemblyFunctionCall call, String text, Table holder) {
        Set<String> unusable = new HashSet<>();
        List<List<String>> layers = new ArrayList<>();
        for (Level level : visibleLevels(holder)) {
            List<String> defs = new ArrayList<>();
            int at = 0;
            for (Expression cte : level.definitions()) {
                String name = nameOf(cte);
                if (cannotMove(level, at++, cte) || readsHolderOrUnusable(cte, text, unusable)) {
                    unusable.add(name);
                } else {
                    unusable.remove(name);
                    defs.add(text.substring(cte.start(), cte.end()));
                }
            }
            layers.add(defs);
        }
        String input = call.query();
        for (int k = layers.size() - 1; k >= 0; k--) {
            if (!layers.get(k).isEmpty()) {
                input = "WITH " + String.join(", ", layers.get(k)) + " SELECT * FROM (" + input + ") AS quvi_fit_scope";
            }
        }
        return input.equals(call.query()) ? call
                : new AssemblyFunctionCall(call.function(), call.start(), call.end(), null, input, call.args());
    }

    /** 호출 자리를 감싼 {@code WITH} 들, 바깥에서 안쪽 순서. */
    private static List<Level> visibleLevels(Expression holder) {
        List<Level> levels = new ArrayList<>();
        for (Expression node = holder; node.parent() != null; node = node.parent()) {
            Expression parent = node.parent();
            With with = parent instanceof With w ? w : parent.node("with") instanceof With w && w != node ? w : null;
            if (with == null) {
                continue;
            }
            List<Expression> all = with.list("expressions");
            int upTo = all.size();
            if (parent instanceof With) {
                for (int i = 0; i < all.size(); i++) {
                    if (all.get(i) == node) {
                        upTo = i;
                    }
                }
            }
            levels.add(0, new Level(all.subList(0, upTo), with.flag("recursive"),
                    all.stream().map(OuterDefinitions::nameOf).toList()));
        }
        return levels;
    }

    // 재귀 WITH 에서는 정의가 자기나 뒤 정의를 읽을 수 있다 — 그런 정의는 떼어 옮기면 뜻이 바뀐다. 그것을 읽지 않는 정의는 평범한 WITH 와
    // 같아 옮겨도 같다. 재귀 WITH 가 아니면 정의는 앞 것만 읽으니 옮겨도 된다.
    private static boolean cannotMove(Level level, int index, Expression cte) {
        if (!level.recursive()) {
            return false;
        }
        Set<String> selfAndLater = new HashSet<>(level.allNames().subList(index, level.allNames().size()));
        for (Table table : cte.findAll(Table.class)) {
            if (table.node("db") == null && selfAndLater.contains(lower(table.name()))) {
                return true;
            }
        }
        return false;
    }

    private static boolean readsHolderOrUnusable(Expression cte, String text, Set<String> unusable) {
        if (text.substring(cte.start(), cte.end()).contains(HOLDER)) {
            return true;
        }
        for (Table table : cte.findAll(Table.class)) {
            if (table.node("db") == null && unusable.contains(lower(table.name()))) {
                return true;
            }
        }
        return false;
    }

    private static String nameOf(Expression cte) {
        Expression alias = cte.node("alias");
        return alias != null && alias.node("this") instanceof Identifier id ? lower(id.name()) : "";
    }

    private static String lower(String name) {
        return name == null ? "" : name.toLowerCase(Locale.ROOT);
    }
}
