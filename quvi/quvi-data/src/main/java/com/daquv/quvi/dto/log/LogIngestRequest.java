package com.daquv.quvi.dto.log;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * web_quvi 가 자기 로그를 quvi-data 로 push 할 때 보내는 배치 페이로드.
 *
 * @param sourceName 논리 소스 이름 (PUSH transport 로 등록돼 있어야 적재됨)
 * @param lines      oldest→newest 순 로그 라인
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LogIngestRequest(
    String sourceName,
    List<String> lines
) {}
