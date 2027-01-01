package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** ReadResources area queryGuard view 의 filters — 잘린 본문을 이어 읽는 offset 은 ReadResources 의 것이다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record QueryGuardViewArgs(Long dbConnectionId, String state, Long sqlId, String sql, Integer k,
                                 Double threshold, String runId, Long stepId, String verdict, String sort,
                                 Integer page, Integer size) {}
