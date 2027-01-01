package com.daquv.quvi.sqlast.exp;

/**
 * 비교 술어. 상류는 다중 상속({@code class EQ(Binary, Predicate)})으로 두지만 JVM 엔 없으므로
 * 마커 인터페이스로 간다 — {@code findAll} 이 아니라 {@code instanceof} 로 걸린다.
 */
public interface Predicate {
}
