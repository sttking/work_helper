package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code PIVOT(… IN ('1' AS 일월))} 의 한 항 — {@code this} 는 값, {@code alias} 는 그 값이 만들 컬럼 이름.
 *
 * <p>평범한 {@link Alias} 와 나누는 이유는 자리다. 여기 별칭은 식에 이름을 붙이는 것이 아니라
 * <b>출력 컬럼을 선언</b>한다 — 없으면 값 자체가 컬럼 이름이 된다.
 */
public final class PivotAlias extends Expression {
}
