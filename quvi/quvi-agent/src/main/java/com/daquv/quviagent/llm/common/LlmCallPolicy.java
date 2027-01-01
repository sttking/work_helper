package com.daquv.quviagent.llm.common;

/**
 * 배포 전체의 LLM 호출 정책 — 이 instance 에서 provider 로 동시에 나가는 호출의 상한과 재시도 정책.
 *
 * @param maxConcurrentCalls 0 = 제한 없음. 모든 provider·node·사용자를 합산한다
 */
public record LlmCallPolicy(int maxConcurrentCalls, LlmRetryPolicy retry) {

    public static final LlmCallPolicy DEFAULT =
            new LlmCallPolicy(LlmCallGate.DEFAULT_MAX_CONCURRENT_CALLS, LlmRetryPolicy.DEFAULT);

    /**
     * 화면이 고칠 수 있는 정책을 들고 오는 자리 — 구현은 저장된 값을 잠깐 들고 있다. 매 LLM 호출이 부른다.
     *
     * <p>계약: 던지지 않는다. 저장된 값을 못 읽으면 마지막으로 읽은 값이나 {@link #DEFAULT} 를 준다.
     */
    @FunctionalInterface
    public interface Source {
        LlmCallPolicy current();
    }
}
