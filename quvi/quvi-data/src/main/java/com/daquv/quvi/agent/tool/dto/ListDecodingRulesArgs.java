package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.dto.decoding.DecodingRuleTargetDto;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ListDecodingRules 인자 — view 가 없으면 규칙 목록이다. column 은 view columnProfileValues 만, offset·profileId·ruleId·target 은
 * Agent 화면의 view 만 받는다. 어느 view 가 무엇을 받는지는 {@code ListDecodingRulesHandler} 가 정한다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ListDecodingRulesArgs(String view, String column, String query, Integer page, Integer limit,
                                    Integer offset, Long profileId, Long ruleId, DecodingRuleTargetDto target) {
}
