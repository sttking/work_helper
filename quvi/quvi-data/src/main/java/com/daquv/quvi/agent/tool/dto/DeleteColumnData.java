package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

public record DeleteColumnData(
        String message,
        String columnName,
        @JsonInclude(JsonInclude.Include.NON_NULL) AffectedTests affectedTests) {}
