package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * UNION / INTERSECT / EXCEPT. 좌변은 {@code this}, 우변은 {@code expression},
 * {@code distinct} 는 {@code ALL} 이 <b>없었다</b>는 뜻이다.
 *
 * <p>이 기반 클래스가 있는 이유는 소비자가 "집합 연산인가" 로 판단하기 때문이다 — 셋을
 * 나열하는 코드가 생기면 넷째를 늘릴 때 한 곳이 빠진다.
 */
public abstract class SetOperation extends Expression {

    public Expression left() {
        return node("this");
    }

    public Expression right() {
        return node("expression");
    }
}
