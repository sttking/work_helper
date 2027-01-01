package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code FETCH FIRST 10 ROWS ONLY} — 표준 SQL 의 개수 제한. Oracle 12c 이후가 이 철자를 쓴다.
 *
 * <p>{@code LIMIT} 와 뜻이 겹치지만 <b>같은 node 로 접지 않는다</b>: {@code WITH TIES} 는
 * 경계값 동률을 다 가져오므로 행 수가 {@code n} 이 아니고, {@code PERCENT} 는 개수 자체가 비율이다.
 * 접으면 재생성이 조용히 행 수를 바꾼다.
 */
public class Fetch extends Expression {
}
