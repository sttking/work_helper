package com.daquv.quvi.agent.tool.dto;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * @param area    읽는 설정 영역. 비우면 영역 목록(ReadResources 는 Settings 화면의 값과 함께), 영역 하나만 맡는 쌍에서는 그 영역
 * @param offset  잘린 응답을 이어 읽는 자리 — 앞 응답의 nextOffset
 * @param view    그 영역 화면이 보이는 기록 하나. 없으면 영역의 설정 값
 * @param filters view 의 거르기와 page — 칸 이름은 그 view 가 영역 읽기에서 적은 것
 * @param id      그 영역에서 이 쌍의 읽기가 돌려준 행 id — 목록이 줄여 보인 그 행의 전부를 읽는다. 없으면 null
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record ReadSettingAreasArgs(String area, Integer offset, String view, Map<String, Object> filters,
                              String id) {

    public ReadSettingAreasArgs(String area, Integer offset) {
        this(area, offset, null, null, null);
    }
}
