package com.daquv.quvi.dto.dbsource;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** DB Source 의 결과 행 상한 설정 — API 본문의 모양이다. {@code cap} 이 null 이면 무제한이다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ResultRowCapDto(Long cap) {
}
