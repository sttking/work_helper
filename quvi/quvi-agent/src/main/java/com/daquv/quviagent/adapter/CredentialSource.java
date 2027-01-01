package com.daquv.quviagent.adapter;

import java.time.Instant;

/**
 * 오케스트레이터 자격의 출처. 자체 루프의 LLM 키는 agent 설정이라 쓰는 곳이 없고, 하니스를 쓰는 어댑터가 {@link #acquire} 로 대화
 * 하나가 쓸 {@link Lease} 를 받는다. 대화는 임대에 고정되고(resume 이 같은 자격의 기록에서만 되므로) 한도가 났을 때만 다시 받는다.
 *
 * <p>풀·사람별 임대는 이 인터페이스의 다른 구현이다 — 어댑터는 임대가 어디서 왔는지 모른다.
 */
public interface CredentialSource {

    static CredentialSource none() {
        return new CredentialSource() {
            @Override
            public boolean standing() {
                return false;
            }
        };
    }

    /**
     * 대화 하나가 쓸 임대. 자격이 필요 없는 출처는 null 을 준다.
     *
     * @param owner 대화 소유자. 사람별 출처가 가른다. null 일 수 있다
     */
    default Lease acquire(String owner, String sessionId) {
        return null;
    }

    /**
     * 이어 열 오케스트레이터 기록이 있는 대화가 받는 임대. 풀은 대화를 다른 계정으로 옮길 때 그 기록을 따라 옮기려고 기록의 이름을
     * 쓴다 — 다른 출처는 {@link #acquire(String, String)} 와 같다.
     *
     * @param recordId 이어 열 오케스트레이터 세션 이름. 새로 여는 대화면 null
     */
    default Lease acquire(String owner, String sessionId, String recordId) {
        return acquire(owner, sessionId);
    }

    /** 이 출처가 지금 임대를 줄 수 있는가 — 풀은 쓸 수 있는 계정이 하나도 없으면 거짓이다. 다른 출처는 늘 참이다. */
    default boolean standing() {
        return true;
    }

    /** 한도로 멈춘 대화를 {@code stoppedAccount} 말고 다른 임대로 이어 갈 수 있는가. 계정을 가르지 않는 출처는 이어 갈 곳이 없다. */
    default boolean canContinue(String stoppedAccount) {
        return false;
    }

    /** 이 계정을 지금 배정할 수 있는가. 계정을 가르지 않는 출처는 모른다. */
    default boolean canRun(String account) {
        return false;
    }

    /** 임대로 도는 오케스트레이터가 알려 온 사용 창을 남긴다. 계정을 가르지 않는 출처는 남기지 않는다. */
    default void observe(Lease lease, UsageWindows windows) {
    }

    /** 오케스트레이터의 거절이 {@code account} 의 한도가 풀리는 때를 말했다. 계정을 가르지 않는 출처는 남기지 않는다. */
    default void heldUntil(String account, Instant resetAt) {
    }

    /** 임대를 돌려준다. 한 임대에 한 번 부른다. */
    default void release(Lease lease, LeaseOutcome outcome) {
    }
}
