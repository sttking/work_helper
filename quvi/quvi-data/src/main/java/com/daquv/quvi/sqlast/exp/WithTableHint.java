package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code WITH (NOLOCK)} — tsql 테이블 힌트. 잠금 지시가 여기 산다. {@code WITH} 없이 적은 옛 철자
 * {@code t (NOLOCK)} 도 이 node 이고, 재생성하면 {@code WITH} 가 붙는다.
 */
public final class WithTableHint extends Expression {
}
