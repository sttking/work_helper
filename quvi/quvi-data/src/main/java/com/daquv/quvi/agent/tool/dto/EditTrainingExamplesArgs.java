package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record EditTrainingExamplesArgs(String node, List<Long> ids, Filter filter, Integer expectedCount,
                                       String status, String memo) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Filter(String source, Boolean legacyKey, String answer, String status) {
    }
}
