package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * EditDecodingRules 의 인자 — 값 규칙은 target column 으로, 답변 본문 규칙(CHARSET_PENALTY)은 kind 로 가리킨다.
 *
 * @param kind    비면 VALUE_PENALTY
 * @param sets    CHARSET_PENALTY 가 막을 문자 집합 이름
 * @param confirm 확인 카드의 [적용] 만 실행으로 읽는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DecodingRuleArgs(String op, String column, Integer strength, Boolean enabled, Boolean stopFollowers,
                               Boolean confirm, String kind, List<String> sets) {
}
