package com.daquv.quviagent.adapter;

/**
 * 오케스트레이터가 도는 동안 쓰는 자격 한 벌 — 어댑터에게만 열려 있다. 디렉토리 경로·토큰·키 중 무엇인지는 그것을 받는 어댑터 구현만
 * 해석하고, agent 코어는 꺼내 보지 않는다.
 *
 * <p>계약: 구현은 {@code toString} 에 값을 싣지 않는다.
 */
public interface Lease {
}
