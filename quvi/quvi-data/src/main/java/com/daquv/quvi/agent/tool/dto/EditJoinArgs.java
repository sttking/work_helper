package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * editJoin args. 대상은 name 이다. newName·newExpr 은 변경 후 값(null 이면 변경 없음).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditJoinArgs(
        String name,
        String newName,
        String newExpr) {}
