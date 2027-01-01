package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** 영역 queryGuard 의 Guard Rule view 의 filters 와 op 의 values — view·op 마다 쓰는 칸만 읽는다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record QueryGuardRuleArgs(Long dbConnectionId, String name, String condition, String guidance, Boolean enabled,
                                 String sql) {
}
