package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

public record DeleteTableData(
        String message,
        String tableName,
        @JsonInclude(JsonInclude.Include.NON_NULL) AffectedTests affectedTests) {}
