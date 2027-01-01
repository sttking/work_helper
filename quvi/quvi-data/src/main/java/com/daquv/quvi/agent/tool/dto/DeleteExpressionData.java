package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

public record DeleteExpressionData(
        String message,
        String expressionName,
        @JsonInclude(JsonInclude.Include.NON_NULL) AffectedTests affectedTests) {}
