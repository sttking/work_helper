package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * ReadEval view status 의 인자. 전부 optional — {@code runId} 가 없으면 이 Branch 의 케이스별 최신 상태다.
 * 케이스 내용(질문·SQL·사유·비교 설정)과 {@code withHistory} 의 이력은 {@code evalCaseIds}·{@code evalCaseRange} 로 고른
 * 케이스에만 실린다. 둘을 함께 주면 합친다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReadEvalStatusArgs(
    Long runId,
    @JsonAlias("testIds") List<Integer> evalCaseIds,
    @JsonAlias("testRange") String evalCaseRange,
    Boolean withQuestions,
    Boolean withResultPreview,
    Boolean withHistory
) {}
