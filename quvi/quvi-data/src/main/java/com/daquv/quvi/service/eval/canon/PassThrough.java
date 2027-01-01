package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.sqlast.AstNodes;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.SqlAst;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.Alias;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.From;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * SQL 이 무엇을 선언했는지 읽으려는 쪽이 공통으로 밟는 자리 — <b>그대로 읽기만 하는 바깥 블록을
 * 벗기고</b> 선언이 실제로 있는 블록과 결과 열 순서대로의 투영을 준다.
 *
 * <p>같은 질의를 CTE 나 파생 테이블로 감싸는 것은 표현 차이일 뿐이라, 최외곽 투영만 보는 읽기는
 * 감싼 쪽에서만 아무것도 못 읽는다. 층마다 이것을 따로 구현하면 층끼리 어긋난다.
 *
 * <p><b>계약</b>: {@code select} 는 벗기고 난 안쪽 블록이라 GROUP BY·WHERE 가 거기 있고,
 * {@code projections} 는 <b>바깥이 고른 순서</b>라 결과 열과 자리로 대응한다. 둘의 길이가 다를 수
 * 있다(바깥이 컬럼을 덜었으면). 투영은 안쪽 것이라 그 별칭이 결과 열 이름이 아닐 수 있다 — 결과 열 이름은 같은 자리의
 * {@code names} 에서 읽는다(이름을 못 읽는 자리는 null).
 */
final class PassThrough {

    private static final int MAX_DEPTH = 8;

    record Block(Select select, List<Expression> projections, List<String> names) {
        private static Block of(Select select) {
            List<String> names = new ArrayList<>();
            for (Expression e : select.projections()) names.add(AstNodes.outputName(e));
            return new Block(select, select.projections(), names);
        }
    }

    private PassThrough() {
    }

    /** 못 읽으면 empty — 파싱 실패, 또는 최상위가 단일 SELECT 가 아닌 경우(집합 연산). */
    static Optional<Block> read(String sql, Dialect dialect) {
        if (sql == null || sql.isBlank()) return Optional.empty();
        Expression parsed;
        try {
            parsed = SqlAst.parseOne(sql, dialect);
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        if (!(AstNodes.unwrapSubquery(parsed) instanceof Select select)) return Optional.empty();
        return Optional.of(flatten(select, Map.of(), 0));
    }

    private static Block flatten(Select select, Map<String, Expression> inheritedCtes, int depth) {
        if (depth > MAX_DEPTH) return Block.of(select);
        Map<String, Expression> visible = visibleCtes(select, inheritedCtes);
        if (visible == null) return Block.of(select);
        Select inner = passThroughSource(select, visible);
        if (inner == null) return Block.of(select);

        Block innerBlock = flatten(inner, visible, depth + 1);
        List<Expression> out = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Expression e : select.projections()) {
            if (isStar(e)) {
                out.addAll(innerBlock.projections());
                names.addAll(innerBlock.names());
                continue;
            }
            Column ref = pickedColumn(e);
            Expression found = ref == null ? null : namedProjection(innerBlock, ref.name());
            // 안쪽에서 대응을 못 찾으면 자리 대응이 깨진다 — 벗기지 않은 것으로 되돌린다.
            if (found == null) return Block.of(select);
            out.add(found);
            String name = AstNodes.outputName(e);
            names.add(name != null ? name : ref.name()); // 괄호만 두른 컬럼은 투영에서 이름이 안 읽힌다
        }
        return new Block(innerBlock.select(), out, names);
    }

    /** 소스 하나를 조건·조인·집계·중복제거 없이 컬럼만 골라 읽는 블록이면 그 안쪽 SELECT, 아니면 null. */
    private static Select passThroughSource(Select select, Map<String, Expression> visibleCtes) {
        if (select.where() != null || !select.joins().isEmpty() || select.isDistinct()) return null;
        if (select.node("group") != null || select.node("having") != null) return null;
        for (Expression e : select.projections()) {
            if (isStar(e)) continue;
            if (pickedColumn(e) == null) return null;
        }
        From from = select.from();
        Expression source = from == null ? null : from.node("this");
        // PIVOT·UNPIVOT 이 걸린 소스는 행 모양을 바꾸는 집계라 그대로 읽는 자리가 아니다 — 벗기면 가장 명시적인 피벗 선언이
        // 사라진다. 여기서 멈춰 그 절을 이 블록에서 읽게 한다.
        if (source != null && !source.list("pivots").isEmpty()) return null;
        return sourceBody(source, visibleCtes) instanceof Select s ? s : null;
    }

    /**
     * 이 블록에서 보이는 CTE — 소문자 이름 → 본문. {@code WITH RECURSIVE} 면 null: 재귀 CTE 의 본문은 자기를 다시 읽어
     * 감싼 질의의 다른 표현이 아니다.
     */
    static Map<String, Expression> visibleCtes(Select select, Map<String, Expression> inherited) {
        Map<String, Expression> visible = new LinkedHashMap<>(inherited);
        Expression with = select.node("with");
        if (with == null) return visible;
        if (with.flag("recursive")) return null;
        for (Expression node : with.list("expressions")) {
            String name = AstNodes.aliasName(node.node("alias"));
            Expression body = AstNodes.unwrapSubquery(node.node("this"));
            if (name != null && body != null) visible.put(name.toLowerCase(Locale.ROOT), body);
        }
        return visible;
    }

    /** FROM 소스 뒤의 본문 — 한정자 없는 테이블이면 {@code ctes} 의 CTE 본문, 파생 테이블이면 그 안쪽. 그 밖은 null. */
    static Expression sourceBody(Expression source, Map<String, Expression> ctes) {
        if (source instanceof Table table && table.name() != null && table.node("db") == null) {
            return ctes.get(table.name().toLowerCase(Locale.ROOT));
        }
        if (source instanceof Subquery) return AstNodes.unwrapSubquery(source);
        return null;
    }

    private static Expression namedProjection(Block block, String name) {
        for (int i = 0; i < block.names().size(); i++) {
            String n = block.names().get(i);
            if (n != null && n.equalsIgnoreCase(name)) return block.projections().get(i);
        }
        return null;
    }

    static boolean isStar(Expression e) {
        return e instanceof Star || (e instanceof Column c && c.node("this") instanceof Star);
    }

    /**
     * 별칭·괄호만 벗긴 컬럼 참조 — 캐스트는 값을 바꾸므로 "컬럼만 고른다" 가 아니다. 벗겨 버리면 안쪽 투영이 캐스트 없이 읽혀
     * 감싼 쪽과 안 감싼 쪽의 읽기가 어긋난다.
     */
    private static Column pickedColumn(Expression e) {
        Expression at = e;
        while (at != null) {
            if (at instanceof Alias alias) at = alias.node("this");
            else if (at instanceof Paren paren) at = paren.node("this");
            else break;
        }
        return at instanceof Column c && c.name() != null && !(c.node("this") instanceof Star) ? c : null;
    }

    static Expression unwrapAlias(Expression e) {
        return e instanceof Alias alias ? alias.node("this") : e;
    }
}
