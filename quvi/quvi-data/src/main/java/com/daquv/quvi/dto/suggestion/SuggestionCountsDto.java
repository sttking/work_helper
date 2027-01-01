package com.daquv.quvi.dto.suggestion;

import java.util.Map;

/**
 * Suggestions 화면이 종류 × 동사 표와 고르는 줄에 보이는 개수. 개수는 보이려는 것이지 판정 근거가 아니다.
 *
 * <p>셋 다 목록과 같은 조건(Batch 포함)으로 세고, 제 차원의 조건만 뺀다.
 *
 * @param cells    "KIND:ACTION" → 개수. 고른 종류·동사는 보지 않는다
 * @param byStatus 상태 → 개수. 고른 상태는 보지 않는다
 * @param bySource 출처 → 개수. 고른 출처는 보지 않는다
 */
public record SuggestionCountsDto(Map<String, Integer> cells, Map<String, Integer> byStatus,
                                  Map<String, Integer> bySource) {}
