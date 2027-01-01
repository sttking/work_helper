package com.daquv.quviagent.relay;

import java.time.Instant;

/**
 * 한 턴의 릴레이 토큰. 오케스트레이터에 주는 것은 이 값 하나이고 사람의 quvi 토큰은 여기에 없다.
 *
 * <p>계약: {@code token} 은 만든 순간에만 평문으로 있다 — 릴레이는 해시만 두고, 로그·이벤트에 옮기지 않는다.
 */
public record WorkflowGrant(String token, Instant expiresAt) {

    @Override
    public String toString() {
        return "WorkflowGrant[expiresAt=" + expiresAt + "]";
    }
}
