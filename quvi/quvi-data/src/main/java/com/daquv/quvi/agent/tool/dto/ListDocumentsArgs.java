package com.daquv.quvi.agent.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * ListDocuments 의 인자 — view 마다 쓰는 칸만 읽는다(없음·documents: query·driftedOnly·citationIssuesOnly·limit,
 * documentQueries·folders: 없음, documentQuery: id·offset·limit, trialRun: sql·universeSourceId·id).
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ListDocumentsArgs(String view, String query, Boolean driftedOnly, Boolean citationIssuesOnly,
                                Integer limit, Long id, String sql, Long universeSourceId, Integer offset) {}
