package com.daquv.quviagent.llm.common;

import java.util.Map;
import java.util.TreeMap;

/**
 * 배포의 재시도 정책 위에 얹는 override — Semantic Layer version 과 node 가 쓴다. 비어 있는 칸은 아래 층을 따른다.
 *
 * @param retries  키별 횟수. 여기 있는 키만 아래 층의 값을 대신한다
 * @param everyKey node 의 횟수 — 있으면 timeout 밖의 모든 키의 횟수를 대신하고 timeout 은 이 값까지만 낮춘다(0 = 그 node 에서는 다시 하지 않는다)
 */
public record LlmRetryOverride(Map<String, Integer> retries, Long baseDelayMs, Long maxDelayMs, Integer everyKey) {

    public static final LlmRetryOverride NONE = new LlmRetryOverride(null, null, null, null);

    /** 어떤 실패도 다시 하지 않는다. {@link #NONE} 과 다르다 — {@code NONE} 은 배포의 정책을 그대로 따른다. */
    public static final LlmRetryOverride NO_RETRY = everyKey(0);

    public LlmRetryOverride {
        Map<String, Integer> kept = new TreeMap<>();
        if (retries != null) {
            retries.forEach((key, count) -> {
                if (key != null && count != null) kept.put(key, count);
            });
        }
        retries = Map.copyOf(kept);
    }

    public static LlmRetryOverride everyKey(int count) {
        return new LlmRetryOverride(null, null, null, count);
    }

    /** node 의 횟수를 얹는다. {@code null}·음수면 그대로 — node 가 정하지 않은 것이다. */
    public LlmRetryOverride withEveryKey(Integer count) {
        if (count == null || count < 0) return this;
        return new LlmRetryOverride(retries, baseDelayMs, maxDelayMs, count);
    }
}
