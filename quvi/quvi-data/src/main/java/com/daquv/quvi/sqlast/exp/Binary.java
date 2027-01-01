package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/** 좌변은 {@code this}, 우변은 {@code expression}. 키 이름은 상류와 같다. */
public abstract class Binary extends Condition {

    public Expression left() {
        return node("this");
    }

    public Expression right() {
        return node("expression");
    }
}
