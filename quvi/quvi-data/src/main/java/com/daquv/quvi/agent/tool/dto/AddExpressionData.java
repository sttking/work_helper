package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.service.tool.ChangeEntry;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record AddExpressionData(
        String message,
        String name,
        List<ChangeEntry> changes,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> descriptionWarnings,
        @JsonInclude(JsonInclude.Include.NON_NULL) String call) {

    public AddExpressionData(String message, String name, List<ChangeEntry> changes) {
        this(message, name, changes, List.of(), null);
    }

    public AddExpressionData(String message, String name, List<ChangeEntry> changes, List<String> descriptionWarnings) {
        this(message, name, changes, descriptionWarnings, null);
    }
}
