package com.daquv.quvi.agent.nl2sql.tool.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * SuggestAddEvalCase 인자 — 답하는 agent 와 운영자 agent 가 같은 schema 를 쓴다. 칸 이름은 Eval 의 JSON 반입 형식과
 * 같다(반복 칸은 번호 붙은 열 대신 배열).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record SuggestAddEvalCaseArgs(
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
    String reason,
    String said
) {

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record AltGoldSqlArg(String sql, String reason) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FollowUpTurnArg(String question, String goldSql, String outcomeType) {}

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ToolLimitArg(String toolName, Integer maxCount) {}
}
