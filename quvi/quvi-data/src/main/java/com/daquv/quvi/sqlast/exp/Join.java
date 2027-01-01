package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code side} 는 LEFT/RIGHT/FULL, {@code kind} 는 INNER/OUTER/CROSS. 둘 다 없으면 방언 기본값이라
 * 원문에 없었다는 뜻이다 — 채워 넣으면 재생성이 원문을 바꾼다.
 */
public final class Join extends Expression {

    public Expression target() {
        return node("this");
    }

    public Expression on() {
        return node("on");
    }
}
