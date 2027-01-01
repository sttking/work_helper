package com.daquv.quvi.agent.tool.dto;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ReviewSuggestion 인자. {@code arguments} 는 다듬은 인자 — 없으면 Suggestion 의 인자 그대로다. {@code dismissReason} 은 카드의
 * 사유 칸에 미리 채울 말일 뿐, 버림은 누른 사람이 그 칸에 남긴 것으로 닫는다. {@code preview} 는 카드를 세우지 않고 읽기만
 * 하는 미리보기 — id 만 받는다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReviewSuggestionArgs(String id, Map<String, Object> arguments, String dismissReason, String preview) {}
