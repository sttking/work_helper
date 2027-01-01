package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.service.tool.ChangeEntry;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record EditColumnData(
        String message,
        String columnName,
        List<ChangeEntry> changes,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> descriptionWarnings,
        @JsonInclude(JsonInclude.Include.NON_NULL) AffectedTests affectedTests) {

    public EditColumnData(String message, String columnName, List<ChangeEntry> changes) {
        this(message, columnName, changes, List.of(), null);
    }
}
