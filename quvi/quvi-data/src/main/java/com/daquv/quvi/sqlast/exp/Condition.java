package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/** 불리언 문맥에 설 수 있는 node. 상류의 계층을 그대로 둔다 — {@code findAll(Condition.class)} 가 쓰인다. */
public abstract class Condition extends Expression {
}
