package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** SubmitAnalysisReview 인자 — 카드에 설 값. confirm 은 카드의 [Apply] 가 붙이고 agent 가 정하지 못한다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SubmitAnalysisReviewArgs(
        String workflowId,
        String overall,
        List<Point> points,
        WouldDo wouldDo,
        List<Candidate> candidates,
        Boolean confirm) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Point(String spot, String agentSaw, String reaction, String reason) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record WouldDo(String when, String action, String checkQuery, String resultSummary) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record Candidate(String signal, String action) {}
}
