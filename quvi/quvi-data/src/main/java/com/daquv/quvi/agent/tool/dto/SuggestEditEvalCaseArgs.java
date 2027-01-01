package com.daquv.quvi.agent.tool.dto;

import java.util.List;

import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs.AltGoldSqlArg;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs.FollowUpTurnArg;
import com.daquv.quvi.agent.nl2sql.tool.dto.SuggestAddEvalCaseArgs.ToolLimitArg;
import com.fasterxml.jackson.annotation.JsonAlias;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * SuggestEditEvalCase 인자. {@code evalCaseId} 는 displayNo. 칸은 바꾸자는 것만 — null 은 그대로, 배열은 통째로 바꾼다
 * (빈 배열은 비운다). null 이 "그대로" 라 결과 비교·성능 한도 칸을 「전역 따름」으로 되돌리는 것은 {@code resetToGlobal} 에 칸 이름으로 온다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SuggestEditEvalCaseArgs(
    @JsonAlias("testId") Integer evalCaseId,
    String question,
    String goldSql,
    List<AltGoldSqlArg> altGoldSqls,
    List<FollowUpTurnArg> followUpTurns,
    List<Integer> conditionCols,
    Boolean ignoreRowOrder,
    Boolean ignoreColumnOrder,
    Boolean allowExtraColumn,
    Boolean allowWiderRange,
    Boolean codeLabelEquivalent,
    Double tolerance,
    String description,
    Long maxNl2sqlTimeMs,
    Long maxSqlExecTimeMs,
    Integer maxTotalToolCalls,
    List<ToolLimitArg> toolLimits,
    String passLevel,
    String evalSplit,
    List<String> resetToGlobal,
    String reason,
    String said
) {}
