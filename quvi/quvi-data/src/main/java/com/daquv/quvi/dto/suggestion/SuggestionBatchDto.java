package com.daquv.quvi.dto.suggestion;

import java.time.LocalDateTime;
import java.util.Map;

/**
 * Batch 하나의 머리 — 같은 MCP session 이 남긴 Suggestion 둘 이상. Batch 는 저장되지 않고 목록에서 유도한다.
 *
 * @param id                 Batch 번호. 그 session 의 workflowId 이고 목록의 {@code batch} 조건에 그대로 쓴다
 * @param count              고른 상태·종류·동작·찾는 말에 맞는 개수
 * @param actions            동작 → 개수. {@code count} 와 같은 조건으로 센다
 * @param applicableEvalCases {@code count} 중 지금 미판정인 Eval Case 개수 — [이 Batch 반영] 이 보내는 건수
 * @param from               맞는 것 중 가장 이른 때
 * @param to                 맞는 것 중 가장 늦은 때
 */
public record SuggestionBatchDto(String id, String userId, int count, Map<String, Integer> actions,
                                 int applicableEvalCases, LocalDateTime from, LocalDateTime to) {}
