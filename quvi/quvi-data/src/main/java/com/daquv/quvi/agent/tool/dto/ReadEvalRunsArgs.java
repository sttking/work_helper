package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ReadEval view runs 의 인자. 전부 optional.
 *
 * <ul>
 *   <li>{@code limit}/{@code offset}: 행 페이지네이션 (기본 limit 10, offset+limit 최대 200).
 * </ul>
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReadEvalRunsArgs(
    Integer limit,
    Integer offset
) {}
