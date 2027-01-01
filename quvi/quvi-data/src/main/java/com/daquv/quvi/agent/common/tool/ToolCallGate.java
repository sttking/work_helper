package com.daquv.quvi.agent.common.tool;

/**
 * tool 을 부르기 직전의 관문 — 이 사람이 이 tool 을 불러도 되는가. {@link ToolDispatcher} 가 모든 호출에서 묻는다.
 *
 * <p>계약: 막히면 tool 은 실행되지 않고, {@link Decision#message()} 가 tool 결과로 agent 에 간다. 대화는 죽지 않는다.
 */
@FunctionalInterface
public interface ToolCallGate {

    /** Tool Policy 가 없는 자리(test·단독 표면)를 위한 것 — 모든 호출을 통과시킨다. */
    ToolCallGate ALLOW_ALL = (actingUserId, tool) -> Decision.ALLOW;

    /** @param actingUserId 인증된 행위자. 없으면 null — 정책이 걸린 tool 은 그때 막힌다 */
    Decision check(String actingUserId, String tool);

    /**
     * @param message agent 에 가는 문구
     * @param reason  Audit Log 의 Reason
     */
    record Decision(boolean allowed, String message, String reason) {
        public static final Decision ALLOW = new Decision(true, null, null);

        public static Decision deny(String message, String reason) {
            return new Decision(false, message, reason);
        }
    }
}
