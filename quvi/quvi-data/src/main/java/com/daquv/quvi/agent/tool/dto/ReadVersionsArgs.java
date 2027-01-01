package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

@JsonIgnoreProperties(ignoreUnknown = true)
public record ReadVersionsArgs(String view, Long versionId, String status, Long fromVersionId, Long toVersionId,
                               Integer offset, String scope, Integer windowChars) {}
