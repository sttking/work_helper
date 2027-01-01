package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** ReadTraining 의 인자 — view 마다 받는 칸은 {@code ReadTrainingHandler} 가 정하고, 그 view 의 인자 record 로 다시 읽힌다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReadTrainingArgs(String view, String node, Integer limit, Integer offset, Long runId,
                               Boolean perQuestion, List<Long> ids, String source, Boolean legacyKey, String answer,
                               String status, Boolean withInput, Integer page, Integer size, Long id,
                               String workflowId) {
}
