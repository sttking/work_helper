package com.daquv.quvi.dto.dbsource;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/** DB Source 의 statement rule 설정 — API 본문의 모양이다. {@code available} 은 읽을 때만 싣는다. */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record StatementRulesDto(List<String> rules, List<String> available) {
}
