package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ListTrainingExamplesArgs(String node, List<Long> ids, String source, Boolean legacyKey, String answer,
                                       String status, Boolean withInput, Integer page, Integer size) {
}
