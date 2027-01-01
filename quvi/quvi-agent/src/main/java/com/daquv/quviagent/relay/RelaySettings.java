package com.daquv.quviagent.relay;

import java.time.Duration;

/**
 * 릴레이의 한도.
 *
 * @param maxResultChars   오케스트레이터에 돌려주는 도구 결과의 글자 상한. 넘으면 잘라 잘렸음을 알린다
 * @param confirmationTtl  쓰기 확인의 수명 — 만료된 확인은 승인해도 거절된다
 * @param tokenLifetime    턴 토큰 수명의 상한 — 턴이 끝나기 전에도 이 시간이 지나면 모른다
 * @param confirmationPoll 대기 중인 확인이 만료·취소를 살피는 간격
 */
public record RelaySettings(int maxResultChars, Duration confirmationTtl, Duration tokenLifetime,
                            Duration confirmationPoll) {

    public static final RelaySettings DEFAULT = new RelaySettings(100_000, Duration.ofMinutes(30),
            Duration.ofHours(1), Duration.ofSeconds(1));

    public RelaySettings {
        if (maxResultChars <= 0) {
            throw new IllegalArgumentException("maxResultChars 는 양수여야 한다");
        }
        if (confirmationTtl == null || confirmationTtl.isZero() || confirmationTtl.isNegative()) {
            throw new IllegalArgumentException("confirmationTtl 은 양수여야 한다");
        }
        if (tokenLifetime == null || tokenLifetime.isZero() || tokenLifetime.isNegative()) {
            throw new IllegalArgumentException("tokenLifetime 은 양수여야 한다");
        }
        confirmationPoll = confirmationPoll == null || confirmationPoll.isNegative() || confirmationPoll.isZero()
                ? Duration.ofSeconds(1) : confirmationPoll;
    }
}
