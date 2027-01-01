package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code (INDEX idx PREFETCH 16 LRU)} — Sybase ASE 가 테이블 이름(또는 별칭) 바로 뒤 괄호 안에 두는
 * 인덱스·프리페치·캐시 지시. {@code this} 가 인덱스 이름, {@code keyword} 가 {@code INDEX} 낱말의
 * 유무(옛 문법 {@code (idx)} 는 없다), {@code prefetch} 가 크기, {@code cache} 가 {@code LRU}/{@code MRU}.
 *
 * <p>다른 방언에서 같은 자리의 괄호는 테이블 함수 호출이다 — 그래서 이 node 는
 * {@code Dialect.parenAfterTableIsIndexHint()} 가 참인 방언에서만 나온다.
 */
public final class ParenTableHint extends Expression {
}
