package com.daquv.quviagent.relay;

import java.time.Duration;

/**
 * 도구 서버 하나에 그 턴의 사람·대화를 알리는 값(SHL-C13)을 찍는 곳 — 서버가 그 값으로 PC call 을 만든다. 모델의 턴이 부르는 도구의 호출에만 실린다.
 */
public interface TurnTokens {

    /**
     * @param audience  부를 서버의 audience
     * @param callLimit 이 도구 호출의 제한 시간 — 값은 여기에 {@link #waits} 를 더한 만큼은 산다. 0 이면 제한이 없다
     * @return 그 서버에 줄 값. 그 서버가 받을 수 없거나(등록에 그 scope 가 없다) 이 사람이 대화를 만든 사람이 아니면 null
     */
    String mint(String person, String sessionId, String audience, Duration callLimit);

    /** 그 값으로 만든 PC call 하나가 끝나기까지 — 값을 받은 서버는 도구 호출을 열어 둔 채 이만큼 기다릴 수 있다. */
    default Duration waits() {
        return Duration.ZERO;
    }
}
