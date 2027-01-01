package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * deleteJoin args. 대상은 name 이다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DeleteJoinArgs(
        String name,
        Boolean confirm) {}
