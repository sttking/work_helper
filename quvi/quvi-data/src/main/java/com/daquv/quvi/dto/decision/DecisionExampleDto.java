package com.daquv.quvi.dto.decision;

import java.time.LocalDateTime;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Training Example 하나.
 *
 * @param answer    사람이 고른 선택지의 뜻. null 이면 아직 고르지 않았다
 * @param reference 가져올 때 그 turn 의 판정 — 정답이 아니다. 답을 고르기 전에는 node 에 따라 가려 null 이다
 * @param referenceBackend 그 판정을 낸 길(HEAD·GENERATION)
 * @param referenceHidden 답을 고르기 전이라 reference 를 가렸다 — reference 가 null 인 까닭이 「없음」이 아니라 「가림」이다
 * @param earlierExchanges 단건 읽기에서만 채운다(목록은 null). Training Run 이 이 예제 앞에 붙이는 앞 교환 가운데 가까운 것 몇 개(오래된 것부터)
 */
public record DecisionExampleDto(Long id, String nodeType, String source, String status, String answer,
                                 String reference, String referenceBackend, boolean referenceHidden, String memo, String sourceWorkflowId, JsonNode input,
                                 String createdBy, LocalDateTime createdAt, LocalDateTime updatedAt,
                                 List<DecisionEarlierExchangeDto> earlierExchanges) {
}
