package com.daquv.quvi.sqlast.exp;

import com.daquv.quvi.sqlast.Expression;

/**
 * {@code COMPUTE SUM(sal), AVG(sal) BY dept} — 결과 뒤에 소계 행을 덧붙이는 Sybase ASE 절.
 * {@code expressions} 가 집계, {@code by} 가 소계 축(없으면 총계 하나). 한 질의에 여럿 올 수 있어
 * 질의의 {@code compute} 키에 목록으로 든다.
 */
public final class Compute extends Expression {
}
