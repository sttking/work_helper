package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

import java.util.List;

/**
 * SELECT 문. 절은 각각 제 키에 산다: {@code expressions}(투영) · {@code from} · {@code joins} ·
 * {@code where} · {@code group} · {@code having} · {@code order} · {@code limit} · {@code offset} ·
 * {@code distinct} · {@code with}.
 *
 * <p>없는 절은 <b>키 자체가 없다</b>. 빈 node 를 넣어 두면 구조 동등성이 "WHERE 없음" 과
 * "WHERE 빈 것" 을 다르게 본다.
 */
public final class Select extends Expression {

    public List<Expression> projections() {
        return list("expressions");
    }

    public Where where() {
        return (Where) node("where");
    }

    public From from() {
        return (From) node("from");
    }

    public List<Expression> joins() {
        return list("joins");
    }

    public boolean isDistinct() {
        return node("distinct") != null;
    }
}
