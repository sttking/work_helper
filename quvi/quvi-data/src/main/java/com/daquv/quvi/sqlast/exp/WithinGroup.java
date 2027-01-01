package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code LISTAGG(x, ',') WITHIN GROUP (ORDER BY y)} — 집계가 <b>제 인자를 어떤 순서로</b>
 * 먹을지 정하는 절.
 *
 * <p>질의의 {@code ORDER BY} 와 같은 문법을 쓰지만 자리가 다르다. 안쪽 {@code Order} 를
 * 질의의 정렬로 착각하면 결과 순서를 바꾸는 재작성이 된다.
 */
public class WithinGroup extends Expression {
}
