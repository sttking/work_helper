package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** ListTables area analysisEvidence view 의 filters — 날짜는 ISO 글이고 화면 요청과 같은 이름을 쓴다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AnalysisEvidenceViewArgs(String table, String kind, String key, String from, String to, String askedBy,
                                       Boolean exactUser, String channel, String stage, String sort, Integer page,
                                       Integer size) {
}
