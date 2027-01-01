package com.daquv.quvi.service.eval.canon;

import com.daquv.quvi.sqlast.ComparisonKey;
import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.dialect.Dialect;
import com.daquv.quvi.sqlast.exp.And;
import com.daquv.quvi.sqlast.exp.Paren;
import com.daquv.quvi.sqlast.exp.Where;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 한쪽 SQL 의 WHERE 에만 있는 조건 — 행 수가 다른 이유를 사유에 실을 때 쓴다.
 *
 * <p>판정에는 쓰지 않는다. 같은 묶음 단위에서 행 수가 다르면 그것만으로 답이 다른 것이고, 여기서
 * 하는 일은 <b>왜 다른지를 SQL 이 이미 말해 둔 자리에서 옮겨 적는 것</b>뿐이다. 그 한 줄이 있으면
 * 결과표를 열지 않고도 그것이 실수인지 정의 선택인지 판단할 수 있다.
 *
 * <p><b>계약</b>: 못 읽으면 빈 목록이다. 조건은 AND 로만 가르고 OR 안쪽은 통째로 하나로 본다 —
 * 부분만 옮겨 적으면 읽는 사람이 없는 조건을 있다고 읽는다.
 */
public final class FilterShape {

    private FilterShape() {
    }

    /** {@code sql} 의 WHERE 에는 있고 {@code other} 에는 없는 조건들의 원문 표기. */
    public static List<String> onlyHere(String sql, String other, Dialect dialect) {
        Map<String, Expression> mine = conjuncts(sql, dialect);
        if (mine.isEmpty()) return List.of();
        mine.keySet().removeAll(conjuncts(other, dialect).keySet());
        List<String> out = new ArrayList<>();
        for (Expression e : mine.values()) out.add(e.sql(dialect));
        return out;
    }

    private static Map<String, Expression> conjuncts(String sql, Dialect dialect) {
        PassThrough.Block block = PassThrough.read(sql, dialect).orElse(null);
        if (block == null) return new LinkedHashMap<>();
        Expression where = block.select().where();
        if (!(where instanceof Where w)) return new LinkedHashMap<>();
        return conjunctsOf(w.node("this"), dialect);
    }

    /** 조건식 하나를 AND 로만 가른 것 — 비교용 정규형 → 원문 식. */
    static Map<String, Expression> conjunctsOf(Expression condition, Dialect dialect) {
        Map<String, Expression> out = new LinkedHashMap<>();
        collect(condition, dialect, out);
        return out;
    }

    private static void collect(Expression e, Dialect dialect, Map<String, Expression> out) {
        if (e == null) return;
        if (e instanceof Paren paren) {
            collect(paren.node("this"), dialect, out);
            return;
        }
        if (e instanceof And and) {
            collect(and.node("this"), dialect, out);
            collect(and.node("expression"), dialect, out);
            return;
        }
        out.putIfAbsent(ComparisonKey.of(e, dialect), e);
    }
}
