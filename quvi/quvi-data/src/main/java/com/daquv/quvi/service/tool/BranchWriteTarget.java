package com.daquv.quvi.service.tool;

/**
 * 쓰기 도구 직전에 쓸 Branch 를 마련하는 state — {@code ToolDispatcher} 가 {@code BranchWriteTools} 의 도구를 넘기기 전에
 * 부른다. 계약: 이미 Branch 위면 아무것도 하지 않는다. 여러 번 불려도 성공하는 fork 는 한 번이고, 실패한 fork 는 다음 호출이
 * 다시 한다.
 */
public interface BranchWriteTarget {

    void beforeBranchWrite();

    /**
     * 쓰기를 받기 전에 agent 가 Branch 를 먼저 열어야 하면 그 안내 — 그때 쓰기는 실행되지 않는다. null 이면 받는다.
     * {@link #beforeBranchWrite} 보다 먼저 묻는다.
     */
    default String branchRequired() {
        return null;
    }

    /**
     * {@code BranchWriteTools#WRITES} 의 도구가 실제로 쓴 직후 — 실패 봉투로 끝났거나 확인 요구에서 멈춘 호출에는 부르지 않는다.
     * 던지지 않아야 한다: 쓰기는 이미 끝났고, 던지면 dispatcher 가 그 호출을 실패로 답한다.
     */
    default void afterBranchWrite() {
    }
}
