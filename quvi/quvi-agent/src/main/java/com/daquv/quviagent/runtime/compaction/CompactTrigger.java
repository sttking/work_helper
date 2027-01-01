package com.daquv.quviagent.runtime.compaction;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 압축이 왜 돌았나 — 압축 node 의 상태에 기록되어 GetWorkflowTrace·운영자 Trace 화면이 읽는다.
 *
 * <p>숫자는 판정에 쓴 그대로다: {@code lastInputTokens} 는 직전 LLM 응답의 {@code usage.inputTokens},
 * {@code budgetTokens} 는 압축 임계.
 */
public record CompactTrigger(Cause cause, Integer lastInputTokens, Integer budgetTokens) {

    // 기록은 이름 문자열로 남는다 — 읽는 쪽이 이 enum 으로 되살리면 여기 없는 이름(TOOL_RESULT_APPEND)이
    // 남은 이전 기록에서 깨진다. 읽는 쪽은 문자열 그대로 둔다.
    public enum Cause {
        /** 직전 LLM 호출의 실측 입력이 budget 을 넘어 다음 호출 전에 압축. */
        INPUT_OVER_BUDGET,
        /** provider 가 context overflow 를 돌려줘 압축 후 재시도. */
        OVERFLOW_RECOVERY,
        /** turn 이 끝난 뒤 누적 history 가 budget 을 넘어 압축. */
        TURN_BOUNDARY,
        /** 운영자의 {@code /compact}. */
        MANUAL
    }

    public static CompactTrigger of(Cause cause, Integer lastInputTokens, Integer budgetTokens) {
        return new CompactTrigger(cause, lastInputTokens, budgetTokens);
    }

    /** node 상태에 넣을 모양 — 값이 있는 칸만. */
    public Map<String, Object> toRecord() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("cause", cause != null ? cause.name() : null);
        if (lastInputTokens != null) m.put("lastInputTokens", lastInputTokens);
        if (budgetTokens != null) m.put("budgetTokens", budgetTokens);
        return m;
    }
}
