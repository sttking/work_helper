package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** ReadProspector area prospector view reads 의 filters — Prospector 화면의 Reads 탭과 같은 거르기. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ProspectorReadsArgs(String result, Integer days, String asker, Integer page, Integer limit) {}
