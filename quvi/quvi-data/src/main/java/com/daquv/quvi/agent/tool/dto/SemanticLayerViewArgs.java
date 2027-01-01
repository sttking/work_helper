package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.daquv.quvi.dto.sl.SlAccessRuleDto;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ListTables area semanticLayer view 의 filters — 잘린 본문을 이어 읽는 offset 은 ListTables 의 것이다.
 *
 * @param format 쓰고 있는 Masking Format — 저장 형태 문자열이거나 규칙 객체라 형을 정하지 않는다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SemanticLayerViewArgs(Long tableId, String visibility, Object format, List<String> values, String sql,
        List<SlAccessRuleDto.Rule> rules, List<String> sqls, String evalProfile) {
}
