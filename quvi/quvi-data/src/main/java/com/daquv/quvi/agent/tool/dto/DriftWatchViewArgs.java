package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** ListTables area driftWatch view drift 의 filters. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record DriftWatchViewArgs(String status, String kind, Integer limit) {}
