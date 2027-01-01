package com.daquv.quvi.agent.tool.dto;

import com.daquv.quvi.service.tool.ChangeEntry;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

public record AddJoinData(
        String message,
        String name,
        List<ChangeEntry> changes,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) List<String> descriptionWarnings) {

    public AddJoinData(String message, String name, List<ChangeEntry> changes) {
        this(message, name, changes, List.of());
    }
}
