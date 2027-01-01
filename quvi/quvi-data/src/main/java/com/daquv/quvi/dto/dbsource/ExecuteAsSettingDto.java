package com.daquv.quvi.dto.dbsource;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * DB Source 의 Execute as subject 설정 — API 본문의 모양이다.
 *
 * @param roleTemplate 주체의 사용자 id 가 들어갈 자리 {@code {{userId}}} 를 반드시 하나 품는다 — 없으면
 *                     모든 주체가 같은 롤로 접혀 "아무도 고르지 않은 주체" 로 돌아간다. 켜져 있을 때만 검사한다
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ExecuteAsSettingDto(Boolean enabled, String roleTemplate, Boolean lowercase) {

    public static final String USER_ID_TOKEN = "{{userId}}";

    public static final ExecuteAsSettingDto OFF = new ExecuteAsSettingDto(false, null, false);

    public boolean isEnabled() {
        return Boolean.TRUE.equals(enabled);
    }

    public boolean isLowercase() {
        return Boolean.TRUE.equals(lowercase);
    }
}
