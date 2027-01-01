package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code SUM(x) FILTER (WHERE x > 1)} — 그 집계 <b>하나만</b> 걸리는 조건.
 *
 * <p>안쪽이 {@code Where} 라 질의의 WHERE 와 node 종류가 같다. 조건을 훑는 쪽이 자리를 안 보면
 * 이 조건이 질의 전체에 걸린 것으로 읽힌다.
 */
public class Filter extends Expression {
}
