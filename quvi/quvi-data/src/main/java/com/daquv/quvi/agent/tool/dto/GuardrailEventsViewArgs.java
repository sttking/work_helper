package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ReadResources area mcpGuardrailEvents view events 의 filters — Guardrail 탭 Event 목록의 규칙 거르기와 page.
 *
 * @param rule 영역 mcpGuardrail 의 규칙 행 id {@code <layer>:<ruleId>}. 없으면 모든 규칙
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record GuardrailEventsViewArgs(String rule, Integer page, Integer size) {}
