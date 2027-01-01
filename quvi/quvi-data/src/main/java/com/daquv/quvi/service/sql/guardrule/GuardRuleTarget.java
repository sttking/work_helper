package com.daquv.quvi.service.sql.guardrule;

import java.util.List;
import java.util.Locale;

import com.daquv.quvi.sqlast.Expression;
import com.daquv.quvi.sqlast.exp.CTE;
import com.daquv.quvi.sqlast.exp.Case;
import com.daquv.quvi.sqlast.exp.Column;
import com.daquv.quvi.sqlast.exp.Connect;
import com.daquv.quvi.sqlast.exp.Distinct;
import com.daquv.quvi.sqlast.exp.Except;
import com.daquv.quvi.sqlast.exp.Exists;
import com.daquv.quvi.sqlast.exp.Fetch;
import com.daquv.quvi.sqlast.exp.Func;
import com.daquv.quvi.sqlast.exp.Group;
import com.daquv.quvi.sqlast.exp.Having;
import com.daquv.quvi.sqlast.exp.Intersect;
import com.daquv.quvi.sqlast.exp.Join;
import com.daquv.quvi.sqlast.exp.Lateral;
import com.daquv.quvi.sqlast.exp.Limit;
import com.daquv.quvi.sqlast.exp.Order;
import com.daquv.quvi.sqlast.exp.Pivot;
import com.daquv.quvi.sqlast.exp.Select;
import com.daquv.quvi.sqlast.exp.Star;
import com.daquv.quvi.sqlast.exp.Subquery;
import com.daquv.quvi.sqlast.exp.Table;
import com.daquv.quvi.sqlast.exp.Union;
import com.daquv.quvi.sqlast.exp.Where;
import com.daquv.quvi.sqlast.exp.Window;
import com.daquv.quvi.sqlast.exp.With;

/**
 * Guard Rule 이 보는 구문 트리 노드의 갈래 — 제품이 정한 어휘다. 규칙 글에서는 소문자 이름으로 쓴다.
 *
 * <p>힌트와 함수 호출은 노드 클래스 하나로 가려지지 않아 {@link GuardRules} 가 따로 모은다.
 */
public enum GuardRuleTarget {
    HINT(true),
    FUNCTION(true),
    TABLE(true, Table.class),
    COLUMN(true, Column.class),
    JOIN(false, Join.class),
    SUBQUERY(false, Subquery.class),
    SELECT(false, Select.class),
    WITH(false, With.class),
    CTE(false, CTE.class),
    UNION(false, Union.class),
    INTERSECT(false, Intersect.class),
    EXCEPT(false, Except.class),
    WHERE(false, Where.class),
    GROUP(false, Group.class),
    HAVING(false, Having.class),
    ORDER(false, Order.class),
    LIMIT(false, Limit.class, Fetch.class),
    DISTINCT(false, Distinct.class),
    WINDOW(false, Window.class),
    CONNECT(false, Connect.class),
    STAR(false, Star.class),
    LATERAL(false, Lateral.class),
    PIVOT(false, Pivot.class),
    EXISTS(false, Exists.class),
    CASE(false, Case.class);

    private final boolean namable;
    private final List<Class<? extends Expression>> types;

    @SafeVarargs
    GuardRuleTarget(boolean namable, Class<? extends Expression>... types) {
        this.namable = namable;
        this.types = List.of(types);
    }

    /** 이름으로 거를 수 있는 갈래인가. */
    public boolean namable() {
        return namable;
    }

    /** 숫자 인자를 가진 갈래인가 — {@code arg} 판정이 읽는다. */
    public boolean hasArguments() {
        return this == HINT || this == FUNCTION;
    }

    List<Class<? extends Expression>> types() {
        return this == FUNCTION ? List.of(Func.class) : types;
    }

    public String word() {
        return name().toLowerCase(Locale.ROOT);
    }

    static GuardRuleTarget ofWord(String word) {
        for (GuardRuleTarget target : values()) {
            if (target.word().equalsIgnoreCase(word)) {
                return target;
            }
        }
        return null;
    }
}
