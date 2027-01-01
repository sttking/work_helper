package com.daquv.quvi.dto.decoding;

/**
 * Decoding Rule 의 target 후보 — 활성 semantic column 하나. {@code target} 을 그대로 규칙에 실어 보낸다. label·type·두 설명은
 * 사람이 이름을 몰라도 찾게 하는 검색거리라 비어 있을 수 있다.
 */
public record DecodingRuleCandidateColumnDto(DecodingRuleTargetDto target, String physicalName, String semanticName,
        String description, String label, String type, String tableDescription) {
}
