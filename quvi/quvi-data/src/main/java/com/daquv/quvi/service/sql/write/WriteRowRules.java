package com.daquv.quvi.service.sql.write;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.daquv.quvi.dto.query.SqlExecutionOption;
import com.daquv.quvi.entity.DbSource;
import com.daquv.quvi.entity.DbType;
import com.daquv.quvi.service.sql.access.AccessShaping;
import com.daquv.quvi.service.sql.access.AccessShapingService;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.analyze.SqlCompiler;
import com.daquv.quvi.service.sql.analyze.WriteBreakdown;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.SqlRewrite;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Delete;
import com.daquv.quvi.sqlast.exp.Insert;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Update;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

/**
 * {@code where} 규칙이 선 테이블에 쓰는 문장을 그 규칙 안에 가둔다. UPDATE·DELETE 는 이 요청자가 보는 행에만 닿고, INSERT·UPDATE 는
 * 남긴 행이 그 요청자가 보는 행인지를 문장이 스스로 답한다({@code RETURNING}).
 *
 * <p>규칙의 술어는 여기서 짓지 않는다 — 같은 테이블을 읽는 한 줄짜리 조회를 읽기의 셰이퍼에 맡기고, 그것이 끼운 WHERE 를 그대로 쓴다.
 * 읽기와 쓰기가 보는 행이 갈리지 않는다.
 *
 * <p>⛔ 가둘 수 있는 모양만 안다 — 그 밖은 거절이다. 모르는 절을 지나치면 규칙 밖의 행에 닿는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WriteRowRules {

    // 이 밖의 인자(FROM·USING·RETURNING·ON CONFLICT·LIMIT·힌트 …)가 든 문장은 가두지 않는다.
    private static final Map<Class<? extends Expression>, Set<String>> PLAIN_ARGS = Map.of(
            Update.class, Set.of("this", "expressions", "where"),
            Delete.class, Set.of("this", "from", "where"),
            Insert.class, Set.of("verb", "into", "this", "columns", "expression", "defaultValues"));

    private final AccessShapingService shaping;

    /**
     * @param sql         돌 문장. 규칙의 값이 들어 있다 — 사람·agent·Audit Log 에 싣지 않는다
     * @param answersRows 결과로 남긴 행마다 boolean 하나를 준다 — 참이 아닌 것이 있으면 되돌려야 한다
     */
    public record Statement(String sql, boolean answersRows) {
    }

    /** @param refusal 가두지 못한 까닭 — 없으면 null 이고 {@code statements} 가 문장마다 하나씩이다 */
    public record Held(String refusal, List<Statement> statements) {
    }

    /**
     * @param ruled 문장이 닿는 이름 가운데 {@code where} 규칙이 선 것({@link WriteFenceLocator.Fence#rowRuled})
     */
    public Held hold(DbSource source, String userId, List<WriteBreakdown.Statement> statements,
            Collection<String> ruled, RequestAttributes attributes) {
        List<Statement> held = new ArrayList<>();
        for (WriteBreakdown.Statement statement : statements) {
            Set<String> own = new LinkedHashSet<>(statement.touchedTables());
            own.retainAll(ruled);
            // 닿는 테이블을 다 읽지 못했으면 규칙이 선 테이블에 닿는지 모른다 — 그대로 보내지 않는다.
            if (own.isEmpty() && statement.tablesKnown()) {
                held.add(new Statement(statement.sql(), false));
                continue;
            }
            Statement one;
            try {
                one = holdOne(source, userId, statement, own, attributes);
            } catch (RuntimeException e) {
                log.info("[Writes] 행 규칙 안에 가두지 못했다 — 거절한다: {}", e.toString());
                one = null;
            }
            if (one == null) {
                return new Held((own.isEmpty() ? "the tables it touches could not all be read, and this DB Source has "
                        + "tables with a row rule" : "a row rule stands on " + String.join(", ", own)) + ". A write to such a table is held "
                        + "to the rows this person may see only as a plain INSERT, UPDATE or DELETE of that one table on "
                        + "a directly connected PostgreSQL: no alias, no FROM, USING, WITH, RETURNING or ON CONFLICT, "
                        + "and the table read nowhere else in the statement or by the rule itself", List.of());
            }
            held.add(one);
        }
        return new Held(null, List.copyOf(held));
    }

    private Statement holdOne(DbSource source, String userId, WriteBreakdown.Statement statement, Set<String> own,
            RequestAttributes attributes) {
        if (source.getDbType() != DbType.POSTGRESQL || source.isProxy() || own.size() != 1 || statement.partial()
                || !statement.tablesKnown()) {
            return null;
        }
        Dialect dialect = Dialect.of(source.resolveDialect());
        String sql = statement.sql();
        if (SqlCompiler.hasExecutableComment(sql, dialect)) {
            return null;
        }
        List<Expression> roots = SqlAst.parseStatements(sql, dialect);
        if (roots.size() != 1 || !plain(roots.get(0))) {
            return null;
        }
        Expression root = roots.get(0);
        if (!(root.node("this") instanceof Table target) || target.node("alias") != null || !target.hasSpan()
                || !sameName(target, own.iterator().next())) {
            return null;
        }
        long mentions = root.findAll(Table.class).stream()
                .filter(t -> t.name() != null && t.name().equalsIgnoreCase(target.name())).count();
        if (mentions != 1) {
            return null;
        }
        String rule = ruleOn(source, userId, sql.substring(target.start(), target.end()), target.name(), attributes,
                dialect);
        if (rule == null) {
            return null;
        }
        String within = sql;
        if (!(root instanceof Insert)) {
            Expression where = root.node("where") == null ? null : root.node("where").node("this");
            if (where != null) {
                within = SqlRewrite.of(sql).wrap(where, "(", ") AND (" + rule + ")").apply();
            } else if (root.node("where") == null) {
                within = sql + " WHERE (" + rule + ")";
            } else {
                return null;
            }
        }
        boolean leavesRows = !(root instanceof Delete);
        String out = leavesRows ? within + " RETURNING (" + rule + ")" : within;
        // 끼운 자리가 문장의 뜻을 바꿨는지 다시 읽어 본다.
        List<Expression> again = SqlAst.parseStatements(out, dialect);
        if (again.size() != 1 || again.get(0).getClass() != root.getClass()
                || (!(root instanceof Insert) && again.get(0).node("where") == null)
                || leavesRows != (again.get(0).arg("returning") != null)) {
            return null;
        }
        return new Statement(out, leavesRows);
    }

    private static boolean plain(Expression root) {
        Set<String> known = PLAIN_ARGS.get(root.getClass());
        if (known == null || (root instanceof Insert && !"INSERT".equals(root.string("verb")))) {
            return false;
        }
        return root.args().entrySet().stream()
                .filter(arg -> arg.getValue() != null && !Boolean.FALSE.equals(arg.getValue())
                        && !(arg.getValue() instanceof Collection<?> c && c.isEmpty()))
                .allMatch(arg -> known.contains(arg.getKey()));
    }

    /** 읽기의 셰이퍼가 이 테이블에 끼우는 WHERE — 끼우지 않았거나 값을 다 채우지 못했거나 규칙이 이 테이블을 다시 읽으면 null. */
    private String ruleOn(DbSource source, String userId, String table, String name, RequestAttributes attributes,
            Dialect dialect) {
        AccessShaping shaped = shaping.shapeForConnection("SELECT 1 FROM " + table, source, userId,
                SqlExecutionOption.EXECUTE, "write", attributes);
        if (shaped.rejected() || !shaped.applied() || !shaped.placeholders().isEmpty()
                || shaped.rules().stream().noneMatch(rule -> "where".equals(rule.type()))) {
            return null;
        }
        List<Expression> read = SqlAst.parseStatements(shaped.sql(), dialect);
        if (read.size() != 1 || !(read.get(0) instanceof Select outer) || outer.node("from") == null
                || !(outer.node("from").node("this") instanceof Subquery view)
                || !(view.node("this") instanceof Select inner) || inner.node("where") == null) {
            return null;
        }
        Expression condition = inner.node("where").node("this");
        if (condition == null || !condition.hasSpan()) {
            return null;
        }
        // RETURNING 안의 하위 질의는 이 문장이 고치기 전의 행을 읽는다 — 남에게 넘긴 행도 규칙에 맞는다고 답한다.
        if (condition.findAll(Table.class).stream().anyMatch(t -> name.equalsIgnoreCase(t.name()))) {
            return null;
        }
        return shaped.sql().substring(condition.start(), condition.end());
    }

    private static boolean sameName(Table target, String written) {
        String[] parts = written.split("\\.");
        return target.name() != null
                && target.name().toLowerCase(Locale.ROOT).equals(parts[parts.length - 1].toLowerCase(Locale.ROOT));
    }
}
