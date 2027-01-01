package com.daquv.quvi.agent.tool.dto;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

/**
 * @param settings Settings 화면의 키 → 새 값({@code area} 를 비우거나 {@code settings} 일 때). 값이 null 이면 그 칸을 비워 제품 기본값으로
 *                 떨어뜨린다
 * @param area     바꾸는 설정 영역. 비우면 Settings 화면의 값(EditResources), 영역 하나만 맡는 쌍에서는 그 영역
 * @param id       영역의 행 — 그 쌍의 읽기가 그 영역에서 돌려준 id
 * @param values   영역의 칸 → 새 값. 비밀 칸은 {@code {"secret": true}} 만. op test 에서는 저장 전의 값으로 시험할 칸
 * @param confirm  확인 카드의 [적용] 만 실행으로 읽는다
 * @param test     op test 가 돌리는 시험 — 그 쌍의 읽기가 그 영역에 실은 {@code tests} 의 이름. 그 밖의 op 는 null
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record EditSettingAreasArgs(Map<String, Object> settings, String area, String op, String id,
                               Map<String, Object> values, Boolean confirm, String test) {

    public EditSettingAreasArgs(Map<String, Object> settings, String area, String op, String id,
                            Map<String, Object> values, Boolean confirm) {
        this(settings, area, op, id, values, confirm, null);
    }

    public EditSettingAreasArgs(Map<String, Object> settings, Boolean confirm) {
        this(settings, null, null, null, null, confirm);
    }

    public EditSettingAreasArgs inArea(String area) {
        return new EditSettingAreasArgs(settings, area, op, id, values, confirm, test);
    }
}
