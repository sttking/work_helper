package com.daquv.quvi.dto.context;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.List;

@Getter
@AllArgsConstructor
public class PromptResponseDto {
    private final Long promptId;
    private final String name;
    private final String content;
    private final List<String> formatFields;
    private final String description;
    private final List<String> agentTypes;
    private final LocalDateTime createdAt;
    private final LocalDateTime updatedAt;
}
