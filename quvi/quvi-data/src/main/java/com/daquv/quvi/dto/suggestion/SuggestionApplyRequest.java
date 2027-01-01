package com.daquv.quvi.dto.suggestion;

import java.util.Map;

/**
 * 판정 카드의 [반영] 이 싣는 값 — 카드를 띄운 대화의 Branch, 카드에 선 인자(null 이면 Suggestion 의 인자), 사람이 함께 바뀌는
 * 것을 보고 확인했는가.
 */
public record SuggestionApplyRequest(Long versionId, Map<String, Object> arguments, Boolean confirm) {}
