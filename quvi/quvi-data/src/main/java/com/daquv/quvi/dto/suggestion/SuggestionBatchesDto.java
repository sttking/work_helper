package com.daquv.quvi.dto.suggestion;

import org.springframework.data.domain.Page;

/**
 * Batch 보기의 한 쪽.
 *
 * @param batches    Batch 머리. 가장 늦게 남은 Batch 부터
 * @param looseTotal 같은 조건에 맞는 것 중 어느 Batch 에도 속하지 않는 낱개의 개수
 */
public record SuggestionBatchesDto(Page<SuggestionBatchDto> batches, int looseTotal) {}
