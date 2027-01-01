package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * 문법을 읽지 않은 원문 조각 — 문장 하나 통째({@code this} 가 여는 낱말, {@code expression} 이 나머지)이거나 문장 안의 한
 * 토막({@code this} 뿐). 글은 토큰을 공백 하나로 이은 것이라 주석·힌트가 빠진다 — 원문 그대로는 span 으로 자른다.
 */
public final class Command extends Expression {
}
