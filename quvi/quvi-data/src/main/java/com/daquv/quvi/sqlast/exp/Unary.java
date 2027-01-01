package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

public abstract class Unary extends Condition {

    public Expression operand() {
        return node("this");
    }
}
