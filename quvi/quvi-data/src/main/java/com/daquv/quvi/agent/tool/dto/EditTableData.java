package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.service.tool.ChangeEntry;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record EditTableData(
        String message,
        String tableName,
        List<ChangeEntry> changes,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> descriptionWarnings,
        @JsonInclude(JsonInclude.Include.NON_NULL) AffectedTests affectedTests) {

    public EditTableData(String message, String tableName, List<ChangeEntry> changes) {
        this(message, tableName, changes, List.of(), null);
    }
}
