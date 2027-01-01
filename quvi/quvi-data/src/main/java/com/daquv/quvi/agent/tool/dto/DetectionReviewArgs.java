package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** EditProspector area anomalyWatchRules op review 의 values — Detection 의 id 는 EditProspector 의 id 다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DetectionReviewArgs(String status, String said) {
}
