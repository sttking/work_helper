package com.daquv.quviagent.adapter;

/**
 * 오케스트레이터 세션이 낸 이벤트 하나의 자리. 세션을 쥔 프로세스가 다시 뜨면 {@code seq} 와 {@code turn} 이 처음부터 다시 세어지므로
 * {@code life} 가 같은 것끼리만 견준다.
 *
 * @param life 세션을 쥔 프로세스의 이름 — 뜰 때마다 다르다
 * @param turn 그 프로세스가 센 턴의 이름
 * @param seq  1 부터 하나씩 오르는 이벤트 번호
 */
public record EventPosition(String life, String turn, long seq) {
}
