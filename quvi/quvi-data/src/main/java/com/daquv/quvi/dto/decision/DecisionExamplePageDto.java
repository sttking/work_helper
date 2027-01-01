package com.daquv.quvi.dto.decision;

import java.util.List;
import java.util.Map;

/**
 * @param distribution 필터를 걸기 전 그 node 의 정답 분포 — 선택지의 뜻마다, 그리고 {@code none}(아직 고르지 않음)
 * @param labeled      필터를 걸기 전 그 node 에서 사용 중이고 답을 고른 예제의 뜻별 수 — 하나도 없는 뜻은 싣지 않는다
 */
public record DecisionExamplePageDto(List<DecisionExampleDto> items, long total, Map<String, Long> distribution,
                                     Map<String, Long> labeled) {
}
