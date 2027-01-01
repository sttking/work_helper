package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** ListCodeMappingRuns 의 인자. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record CodeMappingReadArgs(String columnHint) {
}
