package com.daquv.quvi.agent.nl2sql.tool.dto;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * columnHint 가 없으면 등록된 mapping 목록, query·codeValues 가 없으면 그 mapping 의 값 전부, query 가 있으면 유사도
 * 상위 topK, codeValues 가 있으면 그 코드값마다 등록된 이름. query 와 codeValues 는 함께 오지 않는다.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record RetrieveCodeMappingArgs(String columnHint, String query, Integer topK, List<String> codeValues) {}
