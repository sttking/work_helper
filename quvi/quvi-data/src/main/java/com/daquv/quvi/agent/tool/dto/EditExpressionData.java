package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.service.tool.ChangeEntry;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record EditExpressionData(
        String message,
        String expressionName,
        List<ChangeEntry> changes,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> descriptionWarnings,
        @JsonInclude(JsonInclude.Include.NON_NULL) AffectedTests affectedTests,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> renamedCalls) {

    public EditExpressionData(String message, String expressionName, List<ChangeEntry> changes) {
        this(message, expressionName, changes, List.of(), null, List.of());
    }

    public EditExpressionData(String message, String expressionName, List<ChangeEntry> changes,
                              List<String> descriptionWarnings, AffectedTests affectedTests) {
        this(message, expressionName, changes, descriptionWarnings, affectedTests, List.of());
    }
}
