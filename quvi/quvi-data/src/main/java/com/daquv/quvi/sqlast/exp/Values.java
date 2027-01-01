package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code VALUES (1, 'a'), (2, 'b')} — 행을 직접 적은 질의.
 *
 * <p>{@code SELECT} 없이도 질의라, 읽기 전용 판정에서 {@code Select} 와 같은 편에 선다.
 */
public class Values extends Expression {
}
