package com.daquv.quviagent.adapter;

/**
 * 이벤트를 번호로 읽겠다는 요청 — 세션을 쥔 쪽은 우리가 적었다고 말할 때까지 이벤트를 들고 있고, 다음에 붙는 쪽은 적은 곳 뒤부터 받는다.
 *
 * @param epoch 이 대화의 세션에 붙을 때마다 오르는 수. 더 낮은 수로 오는 쪽은 밀려난 것이다
 * @param after 기록이 담은 마지막 자리. 적은 적이 없으면 null
 */
public record NumberedReading(long epoch, EventPosition after) {
}
