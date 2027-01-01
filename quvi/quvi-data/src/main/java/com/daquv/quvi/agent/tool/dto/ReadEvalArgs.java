package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Map;

/** ReadEval 의 인자 — view 마다 받는 칸은 {@code ReadEvalHandler} 가 정하고, 그 view 의 인자 record 로 다시 읽힌다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReadEvalArgs(
    String view,
    Long runId,
    @JsonAlias("testIds") List<Integer> evalCaseIds,
    @JsonAlias("testRange") String evalCaseRange,
    Boolean withQuestions,
    Boolean withResultPreview,
    Boolean withHistory,
    Integer limit,
    Integer offset,
    Long versionId,
    String triggeredBy,
    String sort,
    Integer page,
    Integer size,
    Long base,
    Long baseVersion,
    Long viewVersionId,
    Long after,
    String q,
    String searchIn,
    String by,
    List<String> group,
    Boolean changed,
    String table,
    String column,
    Integer evalCaseId,
    Long resultId,
    String axis,
    Map<String, List<String>> predSqls,
    List<String> draftSqls
) {}
