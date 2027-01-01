package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * addExpression args. 식별자는 name 이다(version 안에서 유일). 설명은 필드가 아니라 expr 안 주석이다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AddExpressionArgs(
        String name,
        String expr,
        Boolean referenceable) {}
