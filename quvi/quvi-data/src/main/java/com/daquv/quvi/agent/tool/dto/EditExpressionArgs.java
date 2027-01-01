package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * editExpression args. 대상은 name 이다. newName·newExpr·referenceable 은 변경 후 값(null 이면 변경 없음).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditExpressionArgs(
        String name,
        String newName,
        String newExpr,
        Boolean referenceable) {}
