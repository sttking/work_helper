package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonInclude;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record DeleteJoinData(
        String message,
        String name,
        AffectedTests affectedTests) {}
