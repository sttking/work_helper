package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * deleteExpression args. 대상은 name 이다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeleteExpressionArgs(
        String name,
        Boolean confirm) {}
