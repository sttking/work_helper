package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code CREATE [OR REPLACE] 종류 …}. {@code kind} 는 대문자로 접은 종류 낱말들이다({@code GLOBAL TEMPORARY TABLE}).
 * 문법을 읽지 않은 꼬리는 {@code options}·{@code tail} 의 {@link Command} 로 든다.
 */
public final class Create extends Expression {
}
