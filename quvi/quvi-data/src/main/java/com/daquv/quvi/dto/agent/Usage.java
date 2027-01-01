package com.daquv.quvi.dto.agent;

import java.util.Map;

/**
 * 실행 메트릭(옵션). agent 가 노출하면 채우고, 없으면 envelope 에서 생략(NON_NULL).
 * nl2sql-direct 의 metrics 와 같은 정보지만 envelope 공통 위치로.
 */
public record Usage(Long sqlExecTimeMs, Map<String, Integer> toolCallCounts, Integer totalToolCalls) {
}
