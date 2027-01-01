package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Identifier;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Table;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * gold SQL 이 저장된 컬럼을 그대로 읽는 결과 열 — 별칭·괄호만 벗기고, 식·집계·캐스트를 거친 열은 아니다.
 *
 * <p>계약: 못 읽으면 빈 목록이다(모든 열이 계산된 열로 남는다). 열 이름은 결과 열 이름이라 소문자로 돌려주고, 같은 이름이
 * 둘 이상이면 전부 저장된 컬럼일 때만 든다. 투영의 자리가 결과 열과 맞지 않을 수 있는 {@code *} 가 있으면 비운다.
 */
public final class PlainColumns {

    private PlainColumns() {
    }

    public static List<String> of(String goldSql, Dialect dialect) {
        Optional<PassThrough.Block> read = PassThrough.read(goldSql, dialect);
        if (read.isEmpty()) return List.of();
        PassThrough.Block block = read.get();
        // 읽지 못한 조건이 하나라도 있으면 plain 은 비운다 — 틀린 plain 은 계산된 값을 정확 비교로 떨어뜨리지만, 빈 목록은
        // 그 열을 지금처럼 오차 안에서 비교할 뿐이다.
        Set<String> derivedSources = cteNames(goldSql, dialect);
        if (derivedSources == null || !readsBaseTablesOnly(block.select(), derivedSources)) return List.of();

        Map<String, Boolean> plainByName = new HashMap<>();
        for (int i = 0; i < block.projections().size(); i++) {
            Expression e = block.projections().get(i);
            if (PassThrough.isStar(e)) return List.of();
            String name = block.names().get(i);
            if (name == null) continue;
            plainByName.merge(name.toLowerCase(Locale.ROOT), isPlain(e), Boolean::logicalAnd);
        }
        List<String> out = new ArrayList<>();
        plainByName.forEach((name, plain) -> {
            if (plain) out.add(name);
        });
        return out;
    }

    private static boolean isPlain(Expression projection) {
        Expression at = projection;
        while (at != null) {
            if (at instanceof Alias alias) at = alias.node("this");
            else if (at instanceof Paren paren) at = paren.node("this");
            else break;
        }
        return at instanceof Column c && c.name() != null && !PassThrough.isStar(c);
    }

    /**
     * 투영이 읽는 소스가 전부 실제 테이블인가. CTE 나 파생 테이블 위에서 컬럼만 고른 것은 그 안쪽이 집계일 수 있어 저장된
     * 컬럼이라고 말할 수 없다 — 벗겨지는 바깥 블록은 {@link PassThrough} 가 이미 안쪽 투영으로 바꿔 줬으므로, 여기까지 남은
     * CTE·파생 테이블은 조건·조인이 걸려 벗겨지지 못한 것이다.
     */
    private static boolean readsBaseTablesOnly(Select select, Set<String> cteNames) {
        if (select.from() == null || !isBaseTable(select.from().node("this"), cteNames)) return false;
        for (Expression join : select.joins()) {
            if (!(join instanceof Join) || !isBaseTable(join.node("this"), cteNames)) return false;
        }
        return true;
    }

    private static boolean isBaseTable(Expression source, Set<String> cteNames) {
        if (!(source instanceof Table table) || table.identifier() == null || table.name() == null) return false;
        if (!table.list("pivots").isEmpty()) return false;
        return table.node("db") != null || !cteNames.contains(table.name().toLowerCase(Locale.ROOT));
    }

    /** 문장 전체의 CTE 이름. 파싱이 안 되면 null. */
    private static Set<String> cteNames(String sql, Dialect dialect) {
        Expression parsed;
        try {
            parsed = SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            return null;
        }
        Set<String> names = new HashSet<>();
        for (CTE cte : parsed.findAll(CTE.class)) {
            Expression alias = cte.node("alias");
            if (alias != null && alias.node("this") instanceof Identifier id && id.name() != null) {
                names.add(id.name().toLowerCase(Locale.ROOT));
            }
        }
        return names;
    }
}
