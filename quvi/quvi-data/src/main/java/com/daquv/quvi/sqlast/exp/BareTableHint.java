package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code HOLDLOCK} · {@code NOHOLDLOCK} · {@code READPAST} · {@code SHARED} · {@code PARALLEL [n]} —
 * 괄호도 {@code WITH} 도 없이 테이블 뒤에 붙는 Sybase ASE 잠금·병렬 지시. {@code this} 가 낱말,
 * {@code expression} 이 {@code PARALLEL} 의 병렬도(없을 수 있다).
 *
 * <p><b>함정</b>: 이 낱말을 예약어로 두지 않은 방언에서는 별칭으로 읽힌다 — 잠금 지시가 에러 없이
 * 사라진다. Sybase 만 이 낱말들을 예약어로 등록한다.
 */
public final class BareTableHint extends Expression {
}
