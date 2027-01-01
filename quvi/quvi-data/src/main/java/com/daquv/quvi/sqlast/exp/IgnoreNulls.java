package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code LAST_VALUE(x) IGNORE NULLS OVER (…)} — 창 함수가 null 행을 건너뛴다.
 *
 * <p>이 node 는 <b>닫는 괄호 밖</b>에 쓴 형태만 낳는다. 괄호 안({@code LAST_VALUE(x IGNORE NULLS)})은
 * 함수 node 의 {@code nulls} 인자로 남는다 — 두 자리를 한 모양으로 접으면 되돌릴 때 위치를 고를 수
 * 없고, 방언마다 받는 자리가 다르다(BigQuery {@code FIRST_VALUE} 는 괄호 안만, Oracle {@code LAG} 는
 * 괄호 밖만).
 */
public final class IgnoreNulls extends Expression {
}
