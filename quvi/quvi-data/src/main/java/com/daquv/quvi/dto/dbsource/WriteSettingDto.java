package com.daquv.quvi.dto.dbsource;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/** DB Source 의 쓰기 설정 — API 본문의 모양이다. */
@JsonIgnoreProperties(ignoreUnknown = true)
public record WriteSettingDto(Boolean enabled) {
}
