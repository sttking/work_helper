package com.daquv.quvi.service.analysisreview;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * 끝난 turn 하나의 분석 답변을 사람이 본 기록. 항목 틀이 없다 — 분석가가 걸린 지점을 자기 말로 적고, 기준은 쌓인 기록에서 뽑는다.
 *
 * @param reviewer   기록한 사람. 카드를 누른 사람이다
 * @param recordedAt ISO-8601 UTC
 */
@JsonIgnoreProperties(ignoreUnknown = true)
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AnalysisReview(String reviewer, String recordedAt, Overall overall, List<Point> points, WouldDo wouldDo,
                             List<Candidate> candidates) {

    /** 이 답을 믿고 써도 되는가 — 일치율을 잴 때의 손잡이가 될 한 칸. */
    public enum Overall {
        RELIABLE, UNRELIABLE
    }

    /** 걸린 지점에 대한 반응. {@link #ADDED} 는 에이전트가 짚지 않은 지점을 분석가가 더한 것이다. */
    public enum Reaction {
        AGREE, DIFFERENT_REASON, DISAGREE, ADDED
    }

    /**
     * @param spot     trace 의 지점 — turn 의 Node·SQL·결과·답변 문장 중 하나를 가리키는 말
     * @param agentSaw 에이전트가 거기서 본 것. {@link Reaction#ADDED} 이면 비운다
     * @param reason   반응이 에이전트와 다를 때 그 까닭 — 분석가의 말 그대로다
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Point(String spot, String agentSaw, Reaction reaction, String reason) {}

    /** 나라면 — 어느 시점에 무엇을 했을지. 값이 아니라 행동이 남는다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record WouldDo(String when, String action, String checkQuery, String resultSummary) {}

    /** 새 기준 후보 — "이런 신호가 보이면 → 이걸 확인한다" 한 쌍. 이름은 쌓인 뒤에 붙는다. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Candidate(String signal, String action) {}
}
