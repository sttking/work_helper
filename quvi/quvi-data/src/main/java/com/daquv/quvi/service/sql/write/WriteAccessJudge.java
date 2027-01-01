package com.daquv.quvi.service.sql.write;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.daquv.quvi.entity.AccessRuleType;
import com.daquv.quvi.service.sql.access.AccessDenial;
import com.daquv.quvi.service.sql.access.RequestAttributes;
import com.daquv.quvi.service.sql.analyze.SqlCompiler;
import com.daquv.quvi.service.sql.analyze.WriteBreakdown;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Count;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Insert;
import com.daquv.quvi.sqlast.exp.Merge;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Update;
import com.daquv.quvi.sqlast.exp.When;

import lombok.extern.slf4j.Slf4j;

/**
 * 쓰기가 닿는 테이블에 선 {@code deny}·조건 있는 {@code column} 규칙을 이 요청자의 Request Attribute 로 판정한다.
 * 두 규칙의 조건은 속성만 읽으므로({@link AccessDenial#isTrue}) 문장을 다시 쓰지 않고도 판정된다.
 *
 * <p>⛔ 문장을 못 읽으면 가린 컬럼을 짚는지 알 수 없다 — 짚는 것으로 본다. 컬럼을 이름만으로 맞추므로(한정자·별칭을 풀지 않는다)
 * 다른 테이블의 같은 이름도 짚는 것으로 센다: 틀려서 거절이 넓어지는 쪽이다.
 */
@Slf4j
public final class WriteAccessJudge {

    private WriteAccessJudge() {
    }

    /**
     * @param tableClosed 이 요청자에게 닫힌 테이블이 있다 — 닫힌 테이블의 이름은 어디에도 싣지 않는다
     * @param hidden      문장이 짚은, 이 요청자에게 가려진 컬럼의 표기
     * @param unreadable  문장을 못 읽어 가린 컬럼을 짚는지 알 수 없다
     */
    public record Verdict(boolean tableClosed, List<String> hidden, boolean unreadable) {

        public boolean refused() {
            return tableClosed || unreadable || !hidden.isEmpty();
        }
    }

    public static Verdict judge(List<WriteFenceLocator.Rule> rules, WriteBreakdown breakdown, String dialect,
            RequestAttributes attributes) {
        RequestAttributes attrs = attributes != null ? attributes : RequestAttributes.empty();
        boolean closed = false;
        Map<String, String> hidden = new LinkedHashMap<>();
        Set<String> hiddenTables = new LinkedHashSet<>();
        for (WriteFenceLocator.Rule rule : rules) {
            if (AccessDenial.isTrue(rule.condition(), attrs)) {
                continue;
            }
            if (rule.type() == AccessRuleType.DENY) {
                log.info("[Writes] deny 규칙이 이 요청자에게 {} 를 닫았다", rule.table());
                closed = true;
            } else {
                hidden.putAll(rule.hidden());
                hiddenTables.add(lastPart(rule.table()));
            }
        }
        if (hidden.isEmpty()) {
            return new Verdict(closed, List.of(), false);
        }
        Set<String> referenced = new LinkedHashSet<>();
        for (WriteBreakdown.Statement statement : breakdown.statements()) {
            List<Expression> roots = parse(statement, dialect);
            if (roots == null) {
                return new Verdict(closed, List.of(), true);
            }
            for (Expression root : roots) {
                for (Expression node : root.walk()) {
                    if (node instanceof Identifier identifier && identifier.name() != null
                            && hidden.containsKey(identifier.name().toLowerCase(Locale.ROOT))) {
                        referenced.add(hidden.get(identifier.name().toLowerCase(Locale.ROOT)));
                    } else if (expandsEveryColumn(node)) {
                        referenced.addAll(hidden.values());
                    } else if (node instanceof Insert insert && insert.list("columns").isEmpty()
                            && !insert.flag("defaultValues") && insertTarget(insert) instanceof Table target
                            && hiddenTables.contains(lastPart(target.name()))) {
                        // 컬럼을 적지 않은 INSERT 는 표의 모든 컬럼에 값을 넣는다 — 가린 컬럼도 든다.
                        referenced.addAll(hidden.values());
                    }
                }
            }
        }
        return new Verdict(closed, List.copyOf(referenced), false);
    }

    // `*`·`t.*`·MERGE 의 `SET *`·`INSERT *` 는 이름 없이 모든 컬럼을 짚는다. COUNT(*) 는 컬럼 값을 읽지 않는다.
    private static boolean expandsEveryColumn(Expression node) {
        if (node instanceof Star) {
            return !(node.parent() instanceof Count);
        }
        return (node instanceof Update || node instanceof Insert) && node.flag("star");
    }

    // MERGE 의 INSERT 갈래는 대상을 스스로 들지 않는다 — 넣는 곳은 그 MERGE 의 대상이다.
    private static Expression insertTarget(Insert insert) {
        return insert.parent() instanceof When when && when.parent() instanceof Merge merge
                ? merge.node("this") : insert.node("this");
    }

    /** 문장의 트리 — 읽지 못했으면 null. */
    private static List<Expression> parse(WriteBreakdown.Statement statement, String dialectToken) {
        if (statement.partial() || !statement.tablesKnown()) {
            return null;
        }
        try {
            Dialect dialect = Dialect.of(dialectToken);
            if (SqlCompiler.hasExecutableComment(statement.sql(), dialect)) {
                return null;
            }
            List<Expression> roots = SqlAst.parseStatements(statement.sql(), dialect);
            return roots.isEmpty() ? null : roots;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String lastPart(String written) {
        if (written == null) {
            return "";
        }
        String[] parts = written.split("\\.");
        return parts[parts.length - 1].toLowerCase(Locale.ROOT);
    }
}
